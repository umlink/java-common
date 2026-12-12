# 模块与目录

项目通过[根 POM](../../pom.xml) 构建一个可执行 JAR。以下是 Java 包边界，不是 Maven 子模块。Java 路径相对 `src/main/java/com/example/platform/`，资源路径相对 `src/main/resources/`。

| 包 | 职责 |
| --- | --- |
| `PlatformApplication` | 唯一启动入口，装配访问端、业务和公共 Web 能力。 |
| `admin/` | 管理端 Controller、HTTP DTO 和路由鉴权。添加第一个用户端接口时再建立平级的 `h5/`，单独定义它的路由与权限。 |
| `agent/` | Agent 用例、领域规则和 Mapper；SQL 迁移和 XML 按业务目录放入资源路径。 |
| `common/` | 需要共同维持兼容的基础契约，如 `ApiResponse`。 |
| `framework/` | 共享的 Spring Web 异常映射、认证响应和追踪。 |
| `infrastructure/` | 基础设施的按 profile 装配及端点校验。 |

提取公共代码前，明确实际调用方、规则所有者和兼容范围。公共包不得依赖访问端、具体业务或启动类。

## 代码归属与依赖

- **访问端**：在 `controller/` 将 HTTP DTO 转为用例参数，从认证上下文取操作者，调用已装配业务的公开 Service。响应显式选择可公开字段。
- **业务之间**：出现跨业务调用时，使用提供方的公开契约。不得调用另一业务的内部 Service、Mapper 或直接读写其表。
- **Service**：位于 `com.example.platform.<业务名>.service`，负责资源授权、数据加载、事务及用例编排。可依赖领域类型和 Mapper，禁止依赖 Controller、HTTP DTO 或 Web 类型。任务、消息入口复用用例。查询可返回投影。
- **领域与持久化**：`domain/` 仅依赖领域类型和 Java 类型。Mapper 接口位于 `mapper/`。自定义 SQL 的 XML 与接口同名，namespace 为接口全名，语句 ID 与方法同名。通用 CRUD 可只声明接口。写入冲突由用例解释。

Service 默认使用具体类。授权、事务或依赖开始独立演进时再按职责拆分；同一事务内共同决定结果的步骤保持在一个用例中。目录先平铺，按实际需要增加查询、聚合、任务或外部适配包。测试包与源码对应。

## 共用业务模块

Admin 和 H5 各自处理 HTTP 和权限校验，共用公开业务用例。用例接收可信操作者与业务参数，拥有资源授权、事务和数据。访问端不复制业务规则，也不共享本应不同的路由权限。

## 部署与验证

应用从运行目录加载 `config/application.yml`。业务按 profile 启用，使用同一进程、配置入口和端口。Admin、H5 只区分访问端，不是单独的部署模式；需要多实例时，部署同一个 JAR 或镜像的多个副本。旧部署调整见 [从旧版多模块和双应用迁移](../../README.md#从旧版多模块和双应用迁移)。配置归属、同库多业务的扫描路径与版本号见[基础设施](infrastructure.md#配置与迁移)。

### 模块接入清单

1. 在对应业务下建包，通过启动入口扫描或显式导入。可选业务验证默认关闭和启用两种情况。
2. 访问端新增路由时，Controller 与鉴权复用路由常量，并验证本端权限和另一端不能调用受限路由。见 [HTTP 契约](http-api.md#路由与拦截)。
3. 接入 MySQL 时，核对 Mapper、迁移范围及 profile，运行 [MySQL 集成测试](../../README.md#mysql-集成测试)。
4. 装配或打包变更运行根目录 `clean verify`。部署参数变化时验证外部 YAML 覆盖；网关变化时核对完整转发路径。

[架构测试](../../src/test/java/com/example/platform/admin/ModuleBoundariesTest.java)扫描整个应用的生产包，验证公共包依赖方向，以及 Controller/HTTP DTO 与持久化隔离、Service 与 HTTP 隔离、领域只依赖 Java 和领域类型。首次引入跨业务依赖时，验证调用方只访问提供方的公开契约。
