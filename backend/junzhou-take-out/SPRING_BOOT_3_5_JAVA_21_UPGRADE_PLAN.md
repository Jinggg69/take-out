# Spring Boot 3.5 与 Java 21 升级实施计划

> **For agentic workers:** Use `superpowers:executing-plans` or `superpowers:subagent-driven-development` to implement this plan task by task. Track progress with the checkboxes below.

**目标**　将均州点餐后端从 Spring Boot 2.7.3 升至 **3.5.16**，统一三个 Maven 模块的编译目标为 **Java 21（`--release 21`）**。

**迁移方式**　以升级前的 Git 提交和测试结果为基线，将 Boot 版本、必需的依赖及 Jakarta 迁移作为一组可以编译的改动。随后在 Java 21 上回归接口和基础设施，使用同一份候选 JAR 验证测试环境。

**范围依据**　Spring Boot 3.5 和 Java 21 是本次指定的目标。3.5.16 是 3.5 系列最后一个开源维护版本，后续社区补丁不再发布。升级和常规回归初估 **2～4 人日**，前提是能使用独立 MySQL 和 Redis，以及项目现有的模拟支付测试。真实微信商户联调另计。[3.5.16 发布说明](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/)

## 兼容要求

- 管理端和小程序继续使用原有业务 URL、HTTP 方法、JWT 请求头、响应字段、状态码、日期和金额格式。保持权限拦截器顺序及路径范围。
- 保持 MySQL 表结构、Mapper SQL 的业务语义、Redis 业务键与有效期、WebSocket 连接路径和消息格式。本次升级不要求执行数据库迁移。
- 用 Java 21 完成一次全量构建和启动验收。本机可继续使用 JDK 25 开发，Maven 仍输出 Java 21 字节码。部署 JVM 至少为 Java 21。[Spring Boot 3.5 系统要求](https://docs.spring.io/spring-boot/3.5/system-requirements.html)
- 保留 Redis 的 `REDIS_HOST`、`REDIS_PORT`、`REDIS_PASSWORD`、`REDIS_DATABASE` 与 `sky.redis.password` 回退配置。现有 JWT、支付和 OSS 的 `sky.*` 配置仍适用。

## 任务 1　记录 Git 基线和原有测试结果

工作入口为仓库根目录的 [scripts/backend.ps1](../../scripts/backend.ps1)。测试和启动使用本地或独立测试服务。

- [x] 记录升级前的 Git 提交和构建所用的 JDK、Maven 版本。该提交用于查看旧代码和按需重新打包。
- [x] 复用近期测试结果，核对 Redis 测试、失败与跳过项，并保留已有接口断言作为迁移后的对照。

| 基线项 | 结果 |
| --- | --- |
| Git 与构建环境 | `main` 提交 `2c57e3317ba9d478fa104e070031bf06cdcd7e3c`，Spring Boot **2.7.3**，Maven 编译目标 **Java 8**。当前 Maven **3.9.11** 为 IntelliJ 内置版本，运行于 Oracle JDK **25.0.3**。 |
| 测试结果 | 复用 2026 年 11 月 18 日 18:51–18:52 的本地 Surefire XML（`junzhou-server/target/surefire-reports/`）。**73 个测试类，650 项，649 通过、0 失败、0 错误、1 跳过**。Redis 连接、限流和报表缓存集成用例均通过。 |
| 跳过项 | `CatalogMySqlIsolationTest` 由于未设置 `CATALOG_MYSQL_TEST` 而跳过。真实 MySQL 验证安排在任务 3。 |

报告来自当前工作目录，时间晚于基线提交，覆盖全部 73 个现有测试类。已确认后端源码和 POM 与基线一致，Redis 测试报告的类路径包含 Boot 2.7.3，执行 JVM 为 25.0.3。报告本身没有记录 Git SHA，本次以这些证据复用结果。

接口对照使用 `HttpClientTest` 的登录响应断言、`OrderPaymentModuleTest` 的分页、金额和敏感字段断言，以及 `MyOrdersIsolationTest` 的订单时间断言。回归时分别核对自定义 MVC 序列化器的默认 `yyyy-MM-dd HH:mm` 和订单详情接口已有断言覆盖的 `yyyy-MM-dd HH:mm:ss`，按各接口原有格式判断。

遇到难以定位的兼容性问题时，可用 **2.7.18** 作临时检查点，帮助区分补丁升级与 Jakarta 迁移的影响。[Spring Boot 3.0 迁移指南](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-3.0-Migration-Guide)

## 任务 2　迁移 Maven、Jakarta 和 MVC

以下依赖是一组待试编译验证的组合。父 POM 统一管理版本，子模块只声明直接使用的依赖。

| 依赖 | 计划 |
| --- | --- |
| Spring Boot Parent 和构建插件 | Parent 固定为 `3.5.16`。配置处理器去掉写死的 `2.7.3`，由 Boot 3.5 的依赖管理解析。保留显式注解处理器路径和已用于 JDK 25 的 Lombok 配置。 |
| MyBatis Starter | 使用 `org.mybatis.spring.boot:mybatis-spring-boot-starter:3.0.5`。[官方兼容说明](https://github.com/mybatis/spring-boot-starter) |
| PageHelper Starter | 使用 `com.github.pagehelper:pagehelper-spring-boot-starter:2.1.1`。其传递 MyBatis Starter 统一解析到上述 `3.0.5`，保留现有分页调用。[PageHelper 版本](https://central.sonatype.com/artifact/com.github.pagehelper/pagehelper-spring-boot-starter/versions) |
| Druid Starter | 使用 `com.alibaba:druid-spring-boot-3-starter:1.2.28`，继续绑定 `spring.datasource.druid.*`。[Druid Starter](https://central.sonatype.com/artifact/com.alibaba/druid-spring-boot-3-starter/1.2.28) |
| MySQL JDBC、Jackson 2、AspectJ | 将驱动坐标改为 `com.mysql:mysql-connector-j`，由 Boot 管理版本。移除 `junzhou-pojo` 对 Databind `2.9.2` 的固定版本，仅保留模块实际使用的 Jackson 依赖。对 AspectJ 先去掉 `1.9.4` 固定版本，核对依赖管理结果。 |
| OpenAPI | 以 `org.springdoc:springdoc-openapi-starter-webmvc-ui:2.10.1` 替换旧 Knife4j/Springfox。POJO 模块直接依赖 `io.swagger.core.v3:swagger-annotations-jakarta:2.2.55`，与 springdoc 使用的 swagger-core 对齐。[springdoc 发布说明](https://github.com/springdoc/springdoc-openapi/releases/tag/v2.10.1) |

- [x] 在 [父 POM](pom.xml) 设置 `<java.version>21</java.version>`，保留 `<maven.compiler.release>${java.version}</maven.compiler.release>`。核查 `junzhou-common`、`junzhou-pojo` 和 `junzhou-server` 继承同一配置，且保留 Java 方法参数名以供 MVC 参数绑定。
- [x] 更新三个子模块 POM 的受影响依赖。保留 JJWT 0.9.1 和 JAXB 2 API 2.3.1，微信支付和 OSS 继续使用升级前的 HttpClient 4.5.13 和 HttpCore 4.4.15。已签发 JWT 继续按任务 3 的用例验证。
- [x] 用 `rg -n 'javax\.(servlet|websocket|validation|annotation|persistence)' backend/junzhou-take-out -g '*.java'` 枚举生产和测试文件。迁移 Servlet 类型及 `PaymentChannelSettings` 中的 `PostConstruct`。保留 JDK 提供的 `javax.sql`、`javax.crypto`、`javax.imageio` 等包。当前 WebSocket 使用 Spring 的 `TextWebSocketHandler`，验证握手和消息即可。
- [x] 在 `junzhou-server/src/main/java/com/junzhou/config/WebMvcConfiguration.java` 移除 `Docket` 和旧文档资源映射。改用 `WebMvcConfigurer` 让 Boot 注册默认转换器和 springdoc 资源。保留 `addInterceptors` 的顺序与全部匹配规则，并在 `extendMessageConverters` 中保留业务使用的 `JacksonObjectMapper` 和默认字节数组转换器。
- [x] 将 `@Api`、`@ApiOperation`、`@ApiModel`、`@ApiModelProperty` 迁移到 `@Tag`、`@Operation`、`@Schema`。设置 `springdoc.swagger-ui.path=/doc.html` 以保留入口，API 描述迁移到 `/v3/api-docs`。使用旧 `Docket` 的扫描包 `com.junzhou.controller` 作为初始范围。
- [x] 在 `junzhou-server/src/main/resources/application.yml` 把 Redis 客户端属性从 `spring.redis.*` 移到 `spring.data.redis.*`。核对测试和本地外部配置是否使用旧前缀，同步更新。示例配置中的 `sky.redis.*` 是项目自己的配置，继续保留。[Redis 属性迁移](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-3.0-Migration-Guide#redis-properties)
- [x] 用选定 Maven 执行 `mvn -f backend/junzhou-take-out/pom.xml -pl junzhou-server -am clean package dependency:tree -DskipTests`。此步同时编译生产和测试代码，测试执行留到任务 3。预期三个模块编译通过，解析结果没有 Spring Boot 2.x、Spring 5.x、旧 Springfox 或 `javax.servlet` 依赖，MyBatis 和 Jackson 2 的各组件版本分别对齐。命令中的 `mvn` 也可改为调用选定的 `mvn.cmd`。
- [x] 用 `javap -verbose -classpath <模块目录>/target/classes <类全名>` 检查三个模块，依次选取 `com.junzhou.context.BaseContext`、`com.junzhou.dto.EmployeeLoginDTO` 和 `com.junzhou.JunzhouApplication`。预期三者均显示 `major version: 65`，并记录所用 Java 版本。

2026 年 11 月 23 日已完成前两个 POM 步骤。Maven 3.9.11 的 `validate`、`dependency:tree` 和 `help:effective-pom` 均通过。三个模块的有效配置均为 `release=21`、`parameters=true`，配置处理器由 Boot 管理为 3.5.16。依赖树中没有 Spring Boot 2、Spring Framework 5、Springfox 或旧 Servlet API。迁移缓存位于 `local-reports/maven-spring-boot-3516`。随后完成 Jakarta、MVC、OpenAPI 和 Redis 属性迁移。POJO 模块显式声明提供 @DateTimeFormat 的 spring-context，独立 MVC 测试上下文显式启用 MVC 基础设施。

在 Maven 3.9.11 和 JDK 25.0.3 下执行 clean package dependency:tree -DskipTests 成功，生产代码和测试代码均编译通过。三个模块的代表性 class 均为 major version: 65，服务端 JAR 包含 Spring Boot 3.5.16，且未打包本地 application-dev.yml。构建日志位于 local-reports/spring-boot-3516-package.log。测试执行、JDK 21 运行及接口联调继续由任务 3 验收。

## 任务 3　验证接口和业务行为

从仓库根目录运行 `.\scripts\backend.ps1 -Goal test -Test '<测试类名，多个类用半角逗号分隔>'`。优先复用现有测试，补充用例只覆盖升级前后的实际契约差异。

| 回归项 | 检查命令中的测试类及通过条件 |
| --- | --- |
| MVC、登录和隔离 | `HttpClientTest,AdminAuthenticationTest,PlatformAuthenticationTest,UserAuthenticationTest,RequestScopeMvcTest,RbacAuthorizationTest,LoginRateLimitTest`。校验登录与验证码仍可访问，受保护接口保持原有授权行为，其他租户的资源仍不可见。启动后复核实际 MVC 注册的拦截器及路径匹配，包含带尾斜杠的请求。另用旧版签发的、尚未过期的测试 JWT 验证新版登录态。 |
| 微信支付与订单 | `OrderPaymentModuleTest,WeChatNotificationServiceTest,WeChatPayUtilTest,WalletOrderPaymentServiceTest`。确认回调验签、重复通知、退款、钱包支付和金额精度符合旧版。使用模拟支付回归，不触发真实交易。 |
| MySQL 与分页 | `CatalogMySqlIsolationTest` 在一次性本地 MySQL 上执行，设置 `CATALOG_MYSQL_TEST=true`、`CATALOG_MYSQL_PORT`、`CATALOG_MYSQL_USER`、`CATALOG_MYSQL_PASSWORD`。在候选 JAR 的真实数据源路径验证订单与菜品的分页总数、页边界、排序及租户条件，再确认事务回滚。 |
| Redis | `SpringDataRedisTest,MenuCacheTest,ReportCacheRedisTest,RedisRateLimiterTest`。接入独立 Redis，确认数据库编号、密码覆盖、命中与过期、跨租户隔离和限流计数。用旧版写入的代表性键验证新版读取。 |
| WebSocket、JSON 与接口文档 | `OrderSocketIsolationTest,ReportStage6Test`。比对基线 JSON 和订单提醒。用实际启动的应用检查 WebSocket 握手、`/doc.html` 跳转后可加载，以及 `/v3/api-docs` 返回含代表性管理端、用户端路径的有效 OpenAPI JSON。 |

- [x] 使用 Java 21 执行全量验证。隔离测试通过底层 Maven 执行了等效的 `clean verify`，从干净状态重新编译、测试和打包。真实 MySQL 和 Redis 必测项均执行。
- [x] 检查候选 JAR 条目，确认包含 `BOOT-INF/lib/spring-boot-3.5.16.jar`，且未打包本地 `application-dev.yml`。用 Java 21 和外部测试配置启动同一 JAR，实际请求通过。

2026 年 11 月 23 日在便携 OpenJDK **21.0.13.1** 上完成验收。全量测试 **650 项通过，0 失败、0 错误、0 跳过**。基线跳过的 `CatalogMySqlIsolationTest` 本次用一次性 MySQL 8.4 执行并通过。Redis 集成测试使用独立实例、密码和数据库 4。

候选 JAR 验证了 `/doc.html`、`/v3/api-docs`、验证码公开访问、受保护路由和尾斜杠请求的拒绝行为、门店权限、真实 MySQL 分页与排序。通过在隔离库中让第二条写入失败，确认菜品与口味事务回滚。Boot 2.7.3 签发的测试 JWT 和旧 Redis 序列化值在新版可用，认证 WebSocket 握手返回 HTTP 101。

回归中，模拟退款测试曾在入队后立即轮询，受 H2 保存时间四舍五入影响。测试现在显式安排到期后轮询，生产退款逻辑保持原样。微信支付验证使用模拟交易和本地回调测试。真实微信商户、OSS 和部署联调留在任务 4。

本地证据见 [Maven 全量日志](../../local-reports/spring-boot-task3/run-6593a4d0/verify.log) 和 [候选 JAR 验证摘要](../../local-reports/spring-boot-task3/run-2cf7d6aa/smoke-summary.txt)。候选 JAR 的 SHA-256 为 `479f3057ae9f2017ac49ed4523192badc12bc7ea27d6875d3bddf33db39e4f28`。

## 任务 4　更新部署说明并准备回滚

- [x] 更新 [README.md](../../README.md) 和 [scripts/redis.md](../../scripts/redis.md) 的 Boot、Java 21、OpenAPI、Redis 和回滚说明。沿用 `scripts/backend.ps1` 和现有外部配置加载方式。
- [x] 在本地隔离测试环境部署任务 3 的同一候选 JAR。通过管理端浏览器和小程序请求封装验证登录、分页、自取下单、模拟支付、订单提醒及图片上传与读回。
- [x] 演练停止候选应用、恢复旧 JAR，恢复外部配置的 `spring.redis.*` 并重新启动。需要从源码回滚时，从任务 1 的 Git 基线重建并使用旧版对应的 JVM 启动参数及外部配置。
- [x] 验证旧版沿用本次演练的 MySQL 和 Redis，管理员会话、用户登录、同一笔已支付订单查询和支付状态均正常。旧版支付通知路由可达并拒绝未签名请求。本地演练没有接入线上流量。
- [x] 记录候选与回滚产物、代码基线、测试摘要和联调范围。

2026 年 11 月 23 日在 OpenJDK 21.0.13.1、独立 MySQL 8.4 和启用密码的本地 Redis 上完成演练。管理端通过实际浏览器登录和验证码校验，菜品页通过前端代理访问候选 JAR。小程序使用仓库原有请求封装完成登录、报价、自取下单及模拟支付。已认证的管理端 WebSocket 收到新订单和催单消息。OSS SDK 发出 V4 签名上传请求，并从本地协议替身通过 HTTPS 读回图片。

管理端 lint、类型检查、187 项单元测试、2 项代理测试和构建通过。小程序 220 项测试、微信小程序构建和 H5 构建通过。本次使用测试用的微信登录替身、模拟支付和 OSS 替身。未配置独立的真实商户、OSS 测试桶或小程序真机环境，真实外部联调仍待验证。临时库补齐了仓库已有的支付账户、商家发现和模拟支付业务迁移，未修改现有业务库。

候选 JAR 校验值与任务 3 一致，构建来源为 Git 基线 `2c57e3317ba9d478fa104e070031bf06cdcd7e3c` 与当前迁移工作树，尚无新的发布提交。后端跟踪文件相对基线的二进制 diff SHA-256 为 `91334be7fc95cfada750144f49332d8aad3ec50f8554d62a2a55f82e5a991f52`。演练使用的 [Boot 2.7.3 归档 JAR](../../local-reports/points-package-20261118-141148/junzhou-server/target/junzhou-server-1.0-SNAPSHOT.jar) 的 SHA-256 为 `5ce377fe3558c2b28650b26c295a30311895490961c729a5a2de6df024aedd81`。

本地证据见[部署与回滚摘要](../../local-reports/spring-boot-task3/run-9bcdf63f/release-summary.txt)、[管理端浏览器验收](../../local-reports/spring-boot-task3/run-9dbc03b8/browser.log)、[管理端检查](../../local-reports/spring-boot-task4-admin-check.log)和[小程序检查](../../local-reports/spring-boot-task4-miniapp-check.log)。
