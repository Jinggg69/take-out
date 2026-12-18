<h1 align="center">均州点餐餐饮系统</h1>

<p align="center">面向单店与小型连锁餐饮商家的多租户点餐与经营管理平台</p>

<p align="center">
  <img alt="Java 21" src="https://img.shields.io/badge/Java-21-E76F00?style=flat-square&amp;logo=openjdk&amp;logoColor=white">
  <img alt="Spring Boot 3.5.16" src="https://img.shields.io/badge/Spring%20Boot-3.5.16-6DB33F?style=flat-square&amp;logo=springboot&amp;logoColor=white">
  <img alt="Vue 3" src="https://img.shields.io/badge/Vue-3-42B883?style=flat-square&amp;logo=vuedotjs&amp;logoColor=white">
  <img alt="管理端 TypeScript 5.9" src="https://img.shields.io/badge/TypeScript-5.9-3178C6?style=flat-square&amp;logo=typescript&amp;logoColor=white">
  <img alt="管理端 Vite 8" src="https://img.shields.io/badge/Vite-8-646CFF?style=flat-square&amp;logo=vite&amp;logoColor=white">
  <img alt="uni-app 微信小程序" src="https://img.shields.io/badge/uni--app-%E5%BE%AE%E4%BF%A1%E5%B0%8F%E7%A8%8B%E5%BA%8F-07C160?style=flat-square&amp;logo=wechat&amp;logoColor=white">
  <img alt="Redis 缓存" src="https://img.shields.io/badge/Redis-%E7%BC%93%E5%AD%98-DC382D?style=flat-square&amp;logo=redis&amp;logoColor=white">
</p>

<p align="center">
  <a href="#项目概述">项目概述</a> ·
  <a href="#功能介绍">功能介绍</a> ·
  <a href="#技术亮点">技术亮点</a> ·
  <a href="#技术栈">技术栈</a> ·
  <a href="#本地开发">本地开发</a>
</p>

## 项目概述

均州点餐是一套供单店和小型连锁餐厅使用的点餐系统。顾客用微信小程序下单，店员和店长用 Web 后台处理门店业务。平台管理员从同一个登录页进入平台后台，负责商户入驻。

两个后台共用一套 Vue 3 工程。后端是一个 Spring Boot 应用，按公共组件、数据模型和业务服务划分 Maven 模块。

## 功能介绍

### 微信小程序

- **选店页面**。顾客先选商家。商家只有一家门店时直接进入，有多家时再选具体门店。
- **门店菜单**。查看当前门店的分类、菜品和套餐，点单时可以选口味和份数。
- **购物车模块**。每家门店有自己的购物车，切换门店后会显示该店已选的商品。
- **三种点餐方式**。堂食扫桌码，同桌可以继续加菜。到店自取凭取餐号由店员核销。外卖下单时会校验收货地址是否在门店的配送范围内。
- **我的订单**。可以按门店和状态查看自己在当前商家的订单。符合条件的订单可以取消或再来一单。
- **会员中心**。顾客可以开卡、查积分、领券，也可以用积分兑换优惠券。储值充值目前走模拟支付。

### 商户后台

- **菜单管理**。维护分类、菜品和套餐，按门店设置上下架和沽清状态。
- **门店设置**。配置营业时间、点餐方式和费用。
- **订单处理**。后台会提示新订单。店员可以在这里接单、安排配送或核销自取单。
- **堂食桌台**。配置桌台和桌码，顾客扫码后进入该桌当前桌次，店员可在用餐结束后关闭桌次。
- **经营报表**。查看实收、已确认退款、净收款和商品销量。员工可以汇总授权门店的数据，再按页面筛选条件导出 XLSX。
- **员工管理**。给员工分配角色，设置任职门店。
- **会员管理**。设置会员等级和标签，维护储值套餐和优惠券。
- **积分管理**。给选中的会员批量赠分，按筛选条件导出积分流水。
- **首页装修**。编辑轮播图、公告和活动入口，调整模块顺序和主题色。草稿可以在后台预览，发布后顾客才会看到新版首页。

### 平台后台

- **商户管理**。开通商户时同时创建首家门店、商户管理员和初始权限。后续可以修改商户资料、启停商户或做逻辑删除。
- **门店管理**。可以为已有商户新增门店，也可以修改门店资料、启停门店或做逻辑删除。

平台账号使用独立会话，初始化方式见 [平台管理员说明](database/platform-admin.md)。

## 技术亮点

### 多租户数据隔离

商户共用一套 MySQL 表，每个商户对应一个租户。菜品、套餐等商户数据用 `tenant_id` 标记归属，订单和购物车还记录 `store_id`。门店与菜品的上架关系使用带 `tenant_id` 的复合外键，数据库会拦下跨商户的关联。详见 [数据归属约定](database/tenant-ownership-contract.md)。

- **请求**。管理端通过身份验证后，后端从员工记录里查出所属租户，再检查请求指定的门店是否在员工的授权范围内。小程序访问门店业务时用 `X-Store-Id` 提交门店选择，租户 ID 由后端查询门店归属得出。
- **SQL**。以门店订单详情为例，MyBatis 用订单 ID 查询时还会限定当前租户和门店，顾客端再加上本人用户 ID。购物车的读取和更新也按租户、门店、用户限定范围。
- **缓存**。门店菜单和营业状态的 Redis 键都有租户和门店 ID，各门店分别读写自己的缓存。
- **订单提醒**。WebSocket 连接绑定握手时校验过的租户和门店，推送前复查授权，只向与订单归属匹配的连接发送。
- **后台任务**。订单超时处理从候选订单取出租户和门店，建立该笔订单的处理范围后再更新状态。

### 员工权限

商户后台通过 RBAC 检查员工能否接单、退款或核销。角色的数据范围可以设为当前门店、指定门店或本租户的全部门店。

### 订单计价

结算时，后端重新检查商品可售状态并计算费用。下单成功后，商品名称、单价和费用写进订单快照，日后改价也能按下单时的记录查看。

### 购物车并发

加菜、减菜和下单共用用户行锁。创建订单、写入明细和清空本次购物车在同一个事务里提交。

### 下单幂等

提交结果不明时，小程序用原来的 `clientRequestId` 和请求内容重试。后端识别出同一次提交后，返回已创建的订单。

### 履约状态

配送、自取、堂食各自使用对应的履约状态，例如自取单会从制作中进入待取，再由店员核销。

### 取餐号

取餐号按门店分别编号，以北京时间为准，每天从 1 开始。

### 支付确认

微信支付 API v3 的回调先验签，再核对对应订单及金额。回调迟到时，可以主动查单确认支付结果。本地开发可以用模拟收银台走同一套确认流程。详见 [模拟支付说明](database/mock-payment.md)。

### 退款恢复

系统把退款请求写入数据库，由后台任务查询结果并按状态重试。收到成功通知或查到退款成功后，才更新为已退款。

### 菜单缓存

门店菜单按分类缓存。修改菜单的事务提交后，系统切换该租户的缓存版本，下次读取会重新加载菜单。详见 [菜单缓存](backend/junzhou-take-out/MENU_CACHE.md)。

### 报表缓存

工作台和经营报表按租户、授权门店集合、日期范围和视图缓存。导出时直接查询数据库。详见 [报表缓存](backend/junzhou-take-out/REPORT_CACHE.md)。

## 技术栈

| 层级         | 技术                                                                            | 工程目录                                                   |
| ------------ | ------------------------------------------------------------------------------- | ---------------------------------------------------------- |
| 管理端       | Vue 3.5、TypeScript、Vite 8、Pinia、Vue Router、Element Plus、Axios             | [frontend/junzhou-admin-vue3](frontend/junzhou-admin-vue3) |
| 微信小程序   | uni-app、Vue 3.4、Pinia、uni-ui                                                 | [weixin-uniapp](weixin-uniapp)                             |
| 后端         | Java 21、Spring Boot 3.5.16、Spring MVC、MyBatis、Maven                         | [backend/junzhou-take-out](backend/junzhou-take-out)       |
| 数据库与缓存 | MySQL、Redis、Druid、PageHelper                                                 | [database](database)                                       |
| 接口与集成   | Springdoc OpenAPI、WebSocket、Apache POI、微信支付 API v3、阿里云 OSS、百度地图 | [api](api)                                                 |

## 本地开发

准备 JDK 21、Maven 3.6.3+、MySQL 8.4、Redis 和 Node.js 22.18+。小程序联调还需微信开发者工具。每组命令都从仓库根目录开始执行，后端和两个前端各用一个终端。

### 1. 初始化数据库

启动 MySQL，在仓库根目录用客户端连接，例如运行 `mysql -u root -p`。以下命令仅适用于全新、可丢弃的本地模拟库，会创建 `junzhou_take_out` 并重建其中的表。请在同一个 MySQL 连接中依次执行，两个演示标识用于建立首店的模拟账户归属。

```sql
SOURCE database/junzhou.sql;
SET @legacy_payment_mchid = 'MOCK-LOCAL-STORE-1';
SET @legacy_payment_appid = 'MOCK-LOCAL-APP-1';
SOURCE database/migrations/20261103_02_payment_account.sql;
SOURCE database/migrations/20261112_01_merchant_discovery.sql;
```

已有库请按[增量迁移说明](database/migrations/README.md)升级，保留[原有账户身份](database/payment-account-stage2.md)。演示标识不能用于真实商户或历史订单。

### 2. 启动后端

启动 Redis。将 `backend/junzhou-take-out/junzhou-server/src/main/resources/` 下的 [application-dev.example.yml](backend/junzhou-take-out/junzhou-server/src/main/resources/application-dev.example.yml) 复制为同目录的 `application-dev.yml`（已有配置可继续使用），配置 `DB_USERNAME`、`DB_PASSWORD`、`JWT_ADMIN_SECRET`、`JWT_USER_SECRET`。Redis 默认连接 `127.0.0.1:6379`，可通过 `REDIS_HOST`、`REDIS_PORT` 和 `REDIS_PASSWORD` 调整。

```powershell
$env:PAYMENT_CHANNEL = 'mock'
mvn -f backend/junzhou-take-out/pom.xml -DskipTests package
java -jar backend/junzhou-take-out/junzhou-server/target/junzhou-server-1.0-SNAPSHOT.jar --spring.config.additional-location=file:./backend/junzhou-take-out/junzhou-server/src/main/resources/
```

后端默认监听 `8080`，接口文档见 [Swagger UI](http://localhost:8080/doc.html)。小程序登录需要配置 `WECHAT_APPID` 和 `WECHAT_SECRET`。外卖配送范围与图片上传分别使用百度地图和 OSS 配置。本地支付演示可在 `dev` 环境设置 `PAYMENT_CHANNEL=mock`，并为门店配置支付账户关联。详见 [模拟支付配置](database/mock-payment.md#启用)。

### 3. 启动管理端

```powershell
cd frontend/junzhou-admin-vue3
npm ci
npm run dev
```

打开 [管理端](http://127.0.0.1:8889/)。Vite 默认把管理端请求代理到本机 `8080`，可通过 `API_PROXY_TARGET` 更换商户 API 代理目标。首次创建平台账号见 [账号初始化](database/platform-admin.md#初始化第一个平台账号)。

### 4. 运行微信小程序

```powershell
cd weixin-uniapp
npm ci
npm run dev:mp-weixin
```

在微信开发者工具中导入 `weixin-uniapp/unpackage/dist/dev/mp-weixin`，使用与后端微信登录配置一致的 AppID。开发默认请求 `http://localhost:8080`，真机联调通过 `VITE_MINIAPP_API_BASE_URL` 指定设备可访问的后端地址。H5 界面开发可运行 `npm run dev:h5`。详见 [小程序运行说明](weixin-uniapp/README.md)。

### 5. 检查与构建

| 工程   | 执行目录                      | 命令                                           |
| ------ | ----------------------------- | ---------------------------------------------- |
| 后端   | 仓库根目录                    | `mvn -f backend/junzhou-take-out/pom.xml test` |
| 管理端 | `frontend/junzhou-admin-vue3` | `npm run check`                                |
| 小程序 | `weixin-uniapp`               | `npm run check`（自动使用预览域名）             |

真实微信支付、退款通知和真机流程需使用对应的商户、域名和设备完成联调。生产配置与发布步骤见 [部署手册](deploy/README.md)。
