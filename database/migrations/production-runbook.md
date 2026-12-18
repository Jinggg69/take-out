# 已有业务库的生产迁移手册

适用于 Java 21 后端。先用目标库实测结果确定迁移起点，再从发布对应的源码检出 SQL。下列步骤用于保留已有数据的升级。

## 1. 盘点目标库

使用只读账号，确认连接目标、MySQL 版本、SQL 模式、时区、表引擎、字段、索引、约束和触发器。在有既有订单时，同时核对门店的当前收款账户，以及历史订单绑定的账户。运行下面的命令可导出用于比对的结构及计数。将 `DB_NAME` 替换为明确核准的生产库名。登录配置由部署方通过 MySQL 客户端的 login path 或受权限保护的选项文件提供。

```bash
mysql --login-path=junzhou-audit --ssl-mode=VERIFY_IDENTITY --ssl-ca="$MYSQL_CA" \
  --database="$DB_NAME" --batch --skip-column-names \
  < database/migrations/production-readiness.sql > production-readiness.tsv
```

输出含库名、服务器版本与结构，分享前可替换库名。查询付款归属和模拟单只返回计数。MySQL 会按账号权限隐藏部分结构元数据，触发器等项目应由数据库管理员在受控环境补核。旧库出现 `CHECK_SCHEMA_FIRST` 或 `COLUMN_ABSENT` 时，先按实际结构和 [增量迁移说明](README.md) 核对前置阶段。当前版本预期 `PAYMENT_ACCOUNT_TABLES=2`、`DISCOVERY_COLUMNS=3`、`ORDERS_UNBOUND_PAYMENT=0`。有模拟订单时单独核对来源及处理方式。需要跑订单全量统计的查询应在低峰或恢复副本执行。

## 2. 备份并验证可恢复

盘点后先在副本上演练。由 DBA 在维护窗口停止订单写入、管理端写入、支付补偿和退款 worker，确认旧实例不会与新实例同时执行任务。准备停写点备份，记录备份时间、对象存储位置、SHA-256、数据库版本以及可用的快照或时间点恢复信息。以下为逻辑备份示例，目标库应以 InnoDB 为主，备份期间暂停 DDL。

```bash
umask 077
mysqldump --login-path=junzhou-backup --ssl-mode=VERIFY_IDENTITY --ssl-ca="$MYSQL_CA" \
  --single-transaction --routines --triggers --events --hex-blob \
  --no-tablespaces --set-gtid-purged=OFF --result-file="$BACKUP_FILE" "$DB_NAME"
sha256sum "$BACKUP_FILE" > "$BACKUP_FILE.sha256"
```

使用单独的恢复实例，核对备份来源和目标，按原库字符集及排序规则创建恢复库。导入前验证文件校验值，确认 dump 内的 `USE`、账户 DEFINER 和事件语句适合该恢复环境。恢复实例应与生产流量及外部支付隔离。恢复完成后记录耗时、结构、关键表计数和按门店核对的订单及退款金额。正式停写后的备份也要确认校验值和可恢复性。

## 3. 只应用经盘点确认的迁移

如果目标库已到 2026-11-10 报表阶段，并且原支付账户迁移已完成，则之后的结构迁移按下表升序核对。超过该阶段的库从第一项缺失迁移继续。更旧、部分执行或存在自定义修改的库按实际结构从 [逐阶段说明](README.md) 确定起点，先在真实备份恢复的副本上通过。

| 顺序 | 文件 | 重点核对 |
| --- | --- | --- |
| 1 | `20261112_01_merchant_discovery.sql` | 商家与门店发现字段 |
| 2 | `20261112_02_mock_payment.sql` | 订单渠道字段与触发器，历史微信订单渠道保持为 WECHAT |
| 3 | `20261116_01_daily_pickup_number.sql` | 按门店和北京时间业务日补齐取餐号，记录号码变更 |
| 4 | `20261116_01_platform_auth.sql` | 平台账号与会话表 |
| 5 | `20261116_02_platform_management.sql` | 平台审计和软删除字段 |
| 6 | `20261117_02_membership.sql` | 会员、积分、储值和券结构 |
| 7 | `20261118_01_home_decoration.sql` | 商户装修配置和权限 |
| 8 | `20261118_02_points_management.sql` | 积分管理权限 |
| 9 | `20261218_01_catalog_names.sql` | 分类、菜品、套餐名称在各自商户内唯一，核对三个名称索引的列顺序为 tenant_id、name |
| 10 | `20261218_02_order_detail_index.sql` | 订单明细表具有以 order_id 开头的可见索引 |

支付账户迁移若尚未执行，在订单生命周期和租户门店前置迁移完成后，依据 [支付账户说明](../payment-account-stage2.md) 设置同一会话中的真实历史商户号和 AppID，再执行 `20261103_02_payment_account.sql`。多门店历史订单须先核实真实归属。保留旧支付账户凭据供补查和退款使用。

生产迁移使用单独的迁移账号，在已核准的数据库上逐个运行 SQL。保留每一步的文件校验值、执行耗时和退出状态。使用懂 `DELIMITER` 的 MySQL 客户端，在连接中设置 `time_zone='+08:00'`。出错时保持停写并检查已经落地的 DDL，依据错误和恢复演练决定重试或恢复。避免 `--force`，也不要把 `database/junzhou.sql` 导入已有业务库，它包含删表和开发数据。默认商户管理员脚本会创建或授权账号，生产账号由负责人单独建立。

## 4. 切换前后的核验与恢复

1. 迁移完成后复跑只读盘点。按租户和门店核对员工、用户、订单、退款及会员账本行数和总额，抽查订单号、支付交易号、原收款账户和账户映射。核对旧自取订单的号码转换和核销状态。
2. 确认生产运行账号与迁移账号分离，运行账号使用业务所需权限，MySQL 保持内网访问及 TLS 校验。用候选应用验证只读登录、商家发现、订单查询和门店隔离。开放写入前确认回退条件。
3. 仍处于停写窗口且需要回退结构时，将停写点备份恢复到独立实例，验收后再按 DBA 的切换方案操作。恢复到较早时点会遗漏之后的写入。已经恢复接单或收到微信回调后，须先对账并保全新增订单、支付和退款记录，再决定应用兼容回退或数据库恢复方案。
