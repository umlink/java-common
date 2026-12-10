# 模块与目录

[根 POM](../../pom.xml) 直接聚合以下模块。子模块声明直接依赖，依赖单向、无环。`shared/` 只做目录分组。

| 模块 | 职责 |
| --- | --- |
| `platform-admin`、`platform-h5` | 分别打包和部署，各自拥有 Controller、HTTP DTO、路由鉴权、业务装配和部署配置。 |
| `platform-agent` | 普通业务 JAR，拥有 Agent 用例、领域规则、Mapper 和迁移，当前由 Admin 引入。 |
| `shared/platform-common` | 需要共同维持兼容的基础契约，如 `ApiResponse`。 |
| `shared/platform-framework` | 两端复用的 Spring 技术行为，如 Web 异常映射、认证响应和追踪。 |
| `shared/platform-infrastructure` | 中间件依赖、按 profile 装配及端点校验。 |

提取公共代码前，明确实际调用方、规则所有者和兼容范围。单一业务拥有的类型留在业务模块；向其他业务提供的契约放在提供方的 `api/`。

## 代码归属与依赖

- **访问端**：在 `controller/` 将 HTTP DTO 转为用例参数，从认证上下文取操作者，调用已装配业务的公开 Service。`dto/request`、`dto/response` 归访问端，响应显式选择可公开字段。
- **业务之间**：通过提供方的 `api/` 契约或事件协作。表、Mapper 和内部 Service 由所属业务维护。
- **Service**：位于 `com.example.platform.<业务名>.service`，负责资源授权、数据加载、事务及用例编排。可依赖领域类型和 Mapper，禁止依赖 Controller、HTTP DTO 或 Web 类型。任务、消息入口复用用例。查询可返回投影。
- **领域与持久化**：`domain/` 仅依赖领域类型和 Java 类型。Mapper 接口位于 `mapper/`。自定义 SQL 的 XML 与接口同名，namespace 为接口全名，语句 ID 与方法同名。通用 CRUD 可只声明接口。写入冲突由用例解释。

Service 默认使用具体类。授权、事务或依赖开始独立演进时再按职责拆分；同一事务内共同决定结果的步骤保持在一个用例中。目录先平铺，按实际需要增加查询、聚合、任务或外部适配包。测试包与源码对应。

## 部署与验证

每个端从自己的运行目录加载 `config/application.yml`，通过本端业务 profile 装配接口和持久化。配置归属、同库多模块的扫描路径与版本号见[基础设施](infrastructure.md#配置与迁移)。

### 模块接入清单

1. 业务 JAR 注册到根 POM，由用到它的启动模块声明依赖。检查启动类扫描范围、业务 Bean 的 profile 和 Mapper 注册；需 MySQL 时在该端配置 profile 组。
2. 在启动端业务 profile 中分配模块路径段，Controller 和鉴权复用同一路由。见 [HTTP 契约](http-api.md#路由与拦截)。
3. 分别配置受影响端的 JAR 和 YAML。已有网关或部署清单时同步更新，按访问端分流并保留完整路径。
4. 根目录运行 `clean verify`。验证默认启动、启用业务、外部 YAML 覆盖、路由鉴权和另一端路由隔离。持久化改动运行 [MySQL 集成测试](../../README.md#mysql-集成测试)。

[架构测试](../../platform-admin/src/test/java/com/example/platform/admin/ModuleBoundariesTest.java)检查 Admin 及其引用模块。Controller 通过 Service 访问持久化，Controller 和 HTTP DTO 禁止依赖 Mapper、带 `@TableName` 的映射类型及 MyBatis-Plus 类型。Service 独立于 HTTP 入口，领域仅依赖 Java 与领域类型。仅 H5 使用的业务在 H5 补相同边界检查。
