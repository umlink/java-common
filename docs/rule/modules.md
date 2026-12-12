# 模块与目录

[根 POM](../../pom.xml) 构建一个可执行 JAR。Java 包位于 `src/main/java/com/example/platform/`，资源位于 `src/main/resources/`。

| 包 | 职责 |
| --- | --- |
| `PlatformApplication` | 唯一启动入口，装配访问端、业务和公共 Web 能力。 |
| `admin/` | 管理端 Controller、HTTP DTO 和路由鉴权。添加第一个用户端接口时再建立平级的 `h5/`，单独定义它的路由与权限。 |
| `agent/` | Agent 用例和领域规则。[持久化配置](../../src/main/java/com/example/platform/agent/config/AgentPersistenceConfig.java)统一装配 Mapper 和分页插件，SQL 迁移和 XML 按业务目录放入资源路径。 |
| `common/` | 需要共同维持兼容的基础契约，如 `ApiResponse`。 |
| `framework/` | 共享的 Spring Web 异常映射、认证响应和追踪。 |
| `infrastructure/` | 基础设施的按 profile 装配及端点校验。 |

提取公共代码前，明确实际调用方、规则所有者和兼容范围。公共包不得依赖访问端、具体业务或启动类。`common` 只能引用本包及其子包中的项目类型。

## 模块化与可插拔设计

从能独立验收的业务结果出发，确认谁调用、由谁授权、读写哪些状态、哪些变化必须一起提交。业务内部按相同原则划分能力，入口负责协议转换，用例编排必要步骤，独立规则由其所有者维护。

| 变化 | 组织方式 | 验证重点 |
| --- | --- | --- |
| 只在一个流程中出现的简单步骤 | 就地表达，复杂步骤可提取私有方法 | 用例的结果与失败路径 |
| 有独立含义和约束的值 | 在领域对象中规范化和校验 | 纯 Java 边界用例，多入口行为一致 |
| 操作、授权或事务独立变化 | 单独的用例 Service，同一能力的用例可归入 `service/<能力>/` | 权限、提交、失败回滚和重放 |
| 可独立启停或已有替换需求的依赖 | 将装配集中在配置入口，按需隔离具体适配器 | 关闭后不注册相关入口和依赖，开启后功能可用且配置缺失时明确失败 |

以 Agent 创建为例，[名称和创建键](domain.md#多入口复用)各自维护规则。创建用例在同一事务内写入并回读，按初始名称判断幂等冲突。若增加改名操作，可复用名称规则，只修改展示名。用展示名判断创建重放会让先前成功的请求在改名后错误地返回冲突。

同一业务内的能力不得互相循环调用。出现双向依赖时，先核对谁拥有规则和状态，再决定由哪个用例编排。只为实际需要独立演进的能力建包，不给每个步骤增加接口、开关或独立事务。

装配由使用该能力的模块负责。例如只启用 `mysql` 时，数据源可用，Agent 的 Mapper、迁移和分页插件都不加载。将分页插件放在管理端会让业务持久化依赖某个访问入口。[装配测试](../../src/test/java/com/example/platform/admin/InfrastructureProfilesTest.java)分别验证默认关闭、只启用 MySQL 和启用 Agent 的行为。

## 代码归属与依赖

- **访问端**：在 `controller/` 将 HTTP DTO 转为用例参数，从认证上下文取操作者，调用已装配业务的公开 Service。响应显式选择可公开字段。只有管理端自身和启动类可以依赖 `admin`，业务 Mapper 也不能返回管理端 DTO。
- **业务之间**：出现跨业务调用时，使用提供方的公开契约。不得调用另一业务的内部 Service、Mapper 或直接读写其表。
- **Service**：位于 `com.example.platform.<业务名>.service`，负责资源授权、数据加载、事务及用例编排。可依赖领域类型和 Mapper，禁止依赖 Controller、HTTP DTO 或 Web 类型。任务、消息入口复用用例。查询可返回投影。
- **领域与持久化**：`domain/` 仅依赖本业务领域类型和 Java 类型。Mapper 接口位于 `mapper/`。自定义 SQL 的 XML 与接口同名，namespace 为接口全名，语句 ID 与方法同名。通用 CRUD 可只声明接口。写入冲突由用例解释。

Service 默认使用具体类。测试包与源码对应，按能力区分用例、领域规则及外部适配的验证。

## 共用业务模块

Admin 和 H5 各自处理 HTTP 和权限校验，共用公开业务用例。用例接收可信操作者与业务参数，拥有资源授权、事务和数据。访问端不复制业务规则，也不共享本应不同的路由权限。

## 部署与验证

应用从工作目录加载 `config/application.yml`。业务按 profile 启用，各访问端共用进程和端口。多实例部署使用同一个 JAR 或镜像。配置与数据库规则见[基础设施](infrastructure.md#配置与迁移)。

### 模块接入清单

1. 在对应业务下建包，通过启动入口扫描或显式导入。可选业务验证默认关闭和启用两种情况。
2. 访问端新增路由时，Controller 与鉴权复用路由常量，并验证本端权限和另一端不能调用受限路由。见 [HTTP 契约](http-api.md#路由与拦截)。
3. 接入 MySQL 时，核对 Mapper、迁移范围及 profile，运行 [MySQL 集成测试](../../README.md#mysql-集成测试)。
4. 装配或打包变更运行根目录 `clean verify`。部署参数变化时验证外部 YAML 覆盖；网关变化时核对完整转发路径。

[架构测试](../../src/test/java/com/example/platform/admin/ModuleBoundariesTest.java)扫描生产代码的静态依赖，检查一级包之间和 `<业务>.service.<能力>` 之间的循环引用。访问端不可直接操作 Mapper、MyBatis 或 JDBC，Service 不使用 HTTP 类型和 `common.web` 响应契约。新增跨业务调用时，另验调用方只访问提供方的公开契约。
