# 模块与目录

[根 POM](../../pom.xml) 直接聚合以下模块。子模块声明直接依赖，依赖单向、无环。`shared/` 只做目录分组。

| 模块 | 职责 |
| --- | --- |
| `platform-admin`、`platform-h5` | 分别打包和部署，各自拥有 Controller、HTTP DTO、路由鉴权、业务装配和部署配置。 |
| `platform-agent` | 普通业务 JAR，拥有 Agent 用例、领域规则、Mapper 和迁移，当前由 Admin 引入。 |
| `shared/platform-common` | 需要共同维持兼容的基础契约，如 `ApiResponse`。 |
| `shared/platform-framework` | 两端复用的 Spring 技术行为，如 Web 异常映射、认证响应和追踪。 |
| `shared/platform-infrastructure` | 中间件依赖、按 profile 装配及端点校验。 |

提取公共代码前，明确实际调用方、规则所有者和兼容范围。`shared/` 中的模块不得依赖启动端或具体业务。

## 代码归属与依赖

- **访问端**：在 `controller/` 将 HTTP DTO 转为用例参数，从认证上下文取操作者，调用已装配业务的公开 Service。`dto/request`、`dto/response` 归访问端，响应显式选择可公开字段。
- **业务之间**：出现跨业务调用时，使用提供方的 `api/` 契约或公开事件。业务模块不得调用另一业务的内部 Service、Mapper 或直接读写其表。
- **Service**：位于 `com.example.platform.<业务名>.service`，负责资源授权、数据加载、事务及用例编排。可依赖领域类型和 Mapper，禁止依赖 Controller、HTTP DTO 或 Web 类型。任务、消息入口复用用例。查询可返回投影。
- **领域与持久化**：`domain/` 仅依赖领域类型和 Java 类型。Mapper 接口位于 `mapper/`。自定义 SQL 的 XML 与接口同名，namespace 为接口全名，语句 ID 与方法同名。通用 CRUD 可只声明接口。写入冲突由用例解释。

Service 默认使用具体类。授权、事务或依赖开始独立演进时再按职责拆分；同一事务内共同决定结果的步骤保持在一个用例中。目录先平铺，按实际需要增加查询、聚合、任务或外部适配包。测试包与源码对应。

## 共用业务模块

- Admin 和 H5 使用同一业务时，各自直接依赖该业务 JAR。业务模块维护用例、领域规则、资源授权、事务、Mapper 和迁移。两端分别维护 Controller、HTTP DTO、路由权限和部署配置。用例接收可信操作者与业务参数，返回业务结果。
- 每个新增使用端按[模块接入清单](#模块接入清单)装配业务 Bean，通过本端 YAML 启用可选业务。验证共用行为及两端各自的权限和响应契约。共享 JAR 在各自进程执行，内存状态独立。两端读写同一份数据时，明确数据源、迁移责任和部署顺序。

### 二方包发布条件

同仓库由根 Maven 工程统一构建。出现明确的跨仓库消费者，或消费方需要独立锁定和升级版本时，再评估发布到内部 Maven 仓库。

发布前确定维护者、Maven 坐标、公开调用契约、版本及兼容规则。记录配置、传递依赖和迁移要求。用实际消费者验证能从内部仓库解析发布版本并通过关键用例。

## 部署与验证

每个端从自己的运行目录加载 `config/application.yml`，通过本端业务 profile 装配接口和持久化。配置归属、同库多模块的扫描路径与版本号见[基础设施](infrastructure.md#配置与迁移)。

### 模块接入清单

1. 新增业务 JAR 时注册到根 POM。接入已有或新增业务的启动端声明直接依赖，通过扫描或显式导入装配 Bean。可选业务验证默认关闭和启用两种情况。
2. 提供 HTTP 接口时，在启动端分配业务路径段，Controller 与鉴权复用路由。验证本端权限及另一端路由隔离。见 [HTTP 契约](http-api.md#路由与拦截)。
3. 接入 MySQL 时，在使用端配置 profile 组，核对 Mapper 和迁移范围，运行 [MySQL 集成测试](../../README.md#mysql-集成测试)。
4. 装配或打包变更运行根目录 `clean verify`。部署参数变化时验证外部 YAML 覆盖；网关分流变化时核对完整转发路径。

[架构测试](../../platform-admin/src/test/java/com/example/platform/admin/ModuleBoundariesTest.java)扫描 Admin 测试类路径上的生产包，验证公共模块的项目内依赖均指向公共模块。分层检查覆盖 Controller/HTTP DTO 与持久化隔离、Service 与 HTTP 隔离、领域仅依赖 Java 和领域类型。首次增加 H5 专属业务代码时，在 H5 覆盖相应分层；首次引入跨业务依赖时，验证调用方只访问提供方的公开契约。
