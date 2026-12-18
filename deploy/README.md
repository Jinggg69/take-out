# 均州点餐发布手册

服务器包面向使用 systemd 的 Linux 单机，由 Nginx 提供 HTTPS、管理端静态资源和 API 代理。后端运行在 Java 21，监听 `127.0.0.1:8080`。生产 MySQL 和 Redis 由部署方提供。

## 构建发布包

在仓库根目录执行，使用 Python 3.10+ 和 Node.js 22.18+。两个前端目录各运行一次 `npm ci`。

```powershell
python scripts/package-release.py server
python scripts/package-release.py miniapp-preview
python scripts/package-release.py miniapp --api-origin https://YOUR-API-DOMAIN
```

每次打包在 `release-output/` 生成 ZIP 和对应的 SHA-256 文件。服务器包使用已验收并登记在 `deploy/backend-candidate.json` 的后端 JAR，默认取 Maven 的 target 目录，也可以用 `server --jar PATH` 指定。服务器包内的 `release.json` 记录源码版本，`SHA256SUMS` 用于校验解包后的文件。

小程序验证包内采用 `https://api.example.invalid`。正式包需填已在微信公众平台登记的 HTTPS 源站，地址保留域名，省略 `/user` 等路径。构建前核对 `weixin-uniapp/manifest.json` 和 `weixin-uniapp/project.config.json` 的 AppID 与生产 `WECHAT_APPID`。正式 ZIP 解压后，使用微信开发者工具导入包含 `app.json` 的目录。

## 更新后端候选版本

1. 从干净的 Git 检出目录构建，保留完整提交历史。在隔离环境配置测试用 Redis，将 `CATALOG_MYSQL_TEST` 设为 `true`，提供本机测试库的 `CATALOG_MYSQL_PORT`、`CATALOG_MYSQL_USER`、`CATALOG_MYSQL_PASSWORD`。用 `mvn -v` 确认 Java 21。
2. 运行 `mvn -B -ntp -f backend/junzhou-take-out/pom.xml clean verify`，确认 Maven 测试全部通过且没有跳过 MySQL 测试。在隔离库启动生成的 JAR，验收商家发现、权限、菜单、订单和 WebSocket。留存这一份 JAR 及验收记录。
3. 用 `git rev-parse HEAD` 获取已验收的源码提交号，用 `Get-FileHash backend/junzhou-take-out/junzhou-server/target/junzhou-server-1.0-SNAPSHOT.jar -Algorithm SHA256` 获取校验值。将完整提交号和小写哈希写入 `deploy/backend-candidate.json`，单独提交登记文件，再打服务器包。

Maven 固定归档时间，Git 统一 POM 和文本资源换行。在同一工具链上两次干净构建的 JAR 应有相同的 SHA-256。旧工作区若保留 CRLF 资源，请在全新检出目录复核。若打包仍提示不匹配，检查源码提交、JDK、Maven 和本地配置文件，使用已验收制品，保持源码与 JAR 双重校验。

## 首次部署

1. 准备 Linux 主机上的 Java 21、Nginx、curl、Python 3、unzip 和基础命令。确认 8080 可供本机后端使用，外部网络使用 80/443。把 ZIP 和校验文件传到 Linux，运行 `sha256sum -c <ZIP文件名>.sha256`，再解压到受控目录。
2. 在解压目录运行 `sudo bash deploy/linux/setup.sh <正式域名>`。它创建服务用户及目录，安装 systemd 单元，并渲染候选 Nginx 站点配置。
3. 私下填写 `/etc/junzhou/junzhou.env`。保留 root 属主和 0600 权限。生产配置在 `/etc/junzhou/application-prod.yml`，默认验证 MySQL TLS 证书和主机名。TLS 私钥和完整证书链分别安装在 `/etc/junzhou/tls/privkey.pem` 与 `/etc/junzhou/tls/fullchain.pem`。密钥文件留在发布目录之外。
4. 安装前按对应源码提交里的 [数据库迁移说明](../database/migrations/README.md) 核对生产库结构。已有数据时先在恢复副本上演练迁移。已有历史订单需保留其原收款主体。新库也要补齐该版本依赖的支付账户和商家发现迁移。生产数据库变更按审批后的迁移计划执行。
5. 执行 `sudo bash deploy/linux/release.sh install <发布ID>`，例如使用 `release.json` 里的短提交号。脚本校验文件，切换版本，重启后端并检查公开商家接口和保护路由。
6. 审阅 `/etc/junzhou/nginx.conf`。Debian/Ubuntu 的默认布局下，将其安装为 `/etc/nginx/conf.d/junzhou.conf`。执行 `sudo nginx -t`，通过后执行 `sudo systemctl reload nginx`，然后运行 `bash deploy/linux/healthcheck.sh https://<正式域名>`。

Nginx 将 `/api/` 映射到后端 `/admin/`，其余应用入口使用原路径，包括 `/user/`、`/platform/`、`/ws/`、支付和退款通知。服务端日志可用 `sudo journalctl -u junzhou` 查阅。

## 验收与回滚

- 预发验收包括管理端登录、真机登录与首店下单、管理端订单 WebSocket、图片上传和读回，以及所启用的履约流程。正式收款前用小额订单核对支付通知、退款和商户账单。使用真实收款渠道前，核对门店账户映射和历史账户凭据。
- 更新时解压新包，再运行 `sudo bash deploy/linux/release.sh install <新发布ID>`。切换失败且存在旧版时，脚本会重新启动旧版并执行健康检查。需要手动回退时，执行 `sudo bash deploy/linux/release.sh rollback`，再跑公网健康检查。
- 应用回退沿用外置配置和数据库。跨业务迁移的回退须先核对旧版能否读取新版数据。首次部署失败时通过 `journalctl` 检查错误并重试；首次部署没有上一版本可切回。
