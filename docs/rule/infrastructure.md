# 基础设施接入

## 配置与迁移

- 驱动、starter 和客户端在[根 POM](../../pom.xml) 声明，版本由父 BOM 与项目统一管理。MySQL、Redis、Elasticsearch 均按 profile 装配，启用时校验必需端点。地址、凭据和启用示例见[本地 YAML](../../config/application.example.yml)。业务专用适配放在对应业务包。
- 应用选择业务 profile；业务包维护 SQL、Mapper XML 和业务参数。例如 [Agent 入口配置](../../src/main/resources/application-agent.yml)导入 [Agent 持久化配置](../../src/main/resources/agent-persistence.yml)。成组业务参数用模块前缀和 `@ConfigurationProperties` 校验。
- 同进程共享连接由部署配置统一绑定。多个业务包共用数据源时，应用按启用组合汇总 `spring.flyway.locations` 和 `mybatis-plus.mapper-locations`，共用迁移历史表时统一分配版本号。已发布迁移保留版本和校验和。
- 优先复用 Spring 管理的连接池和客户端。确需多个连接池或客户端时，用独立属性前缀、命名 Bean、显式注入；多数据源明确各自的事务管理器、Mapper 和迁移范围。
- [基础设施过滤器](../../src/main/java/com/example/platform/infrastructure/InfrastructureImportFilter.java)从 Boot 的公开自动配置类获取包名。[装配测试](../../src/test/java/com/example/platform/admin/InfrastructureProfilesTest.java)读取相关模块实际声明的自动配置，验证停用时全部排除，并检查单独启用和缺少端点的行为。升级 Boot 时仍需核对是否拆出了新的依赖模块。

## 测试配置隔离

启动完整 Web 上下文时使用 [`@PlatformWebTest`](../../src/test/java/com/example/platform/PlatformWebTest.java)。使用 Context Runner 加载配置时复用 [`IsolatedTestContextLoader.loadConfig`](../../src/test/java/com/example/platform/IsolatedTestContextLoader.java)。两者在加载配置前移除宿主环境变量和 JVM 系统属性来源，限定从 classpath 读取配置，避免工作目录的部署配置触发迁移。

真实数据库连接由 [MySQL 集成测试](../../README.md#mysql-集成测试)显式注入。验证打包 JAR 的外部配置时，使用临时工作目录和测试专用环境变量。

## MyBatis-Plus 与分页

- [根 POM](../../pom.xml) 同版管理 Boot 4 Starter 和 `mybatis-plus-jsqlparser`。应用使用一套 MyBatis-Plus 自动配置，通过业务 profile 注册 Mapper 和分页配置。
- 业务 profile 通过 `@MapperScan` 注册本模块接口。自定义 XML 放在 `mybatis/<业务>/`，用 `mybatis-plus.mapper-locations` 的 `classpath*:` 路径显式加载。目录避开默认的 `mapper/` 通配扫描，使业务 SQL 随 profile 启用。
- 普通单表 CRUD 优先用 `BaseMapper` 和 Lambda Wrapper。映射类型归业务持久化层，用 `@TableName` 显式声明对应表。确定主键策略、允许更新的字段及清空字段的语义。Service 负责资源授权与事务。幂等、锁和复杂查询等有专门语义的操作使用自定义 SQL。表结构由 Flyway 迁移管理。
- 接口查询按用例显式选列，使用 Lambda Wrapper 的 `select` 或 SQL 投影。只读取响应组装、授权和业务判断实际需要的值。仅用于数据库过滤、连接或排序的列通常无需返回。避免先查整行再裁剪 DTO，以及为未返回且用例不使用的关联数据追加查询。改动时核对实际查询的列和关联范围。
- 使用分页的 `SqlSessionFactory` 装配一条 Plus 拦截器链，分页放最后。当前在 `agent` profile 下使用 MySQL 方言，单页上限 100。单次查询的 `IPage.maxLimit()` 优先于插件设置，覆盖值须为不超过插件上限的正整数。入参校验见 [HTTP 分页契约](http-api.md#分页接口)。
- 记录查询和 COUNT 使用相同的可见范围与业务筛选。排序字段由服务端固定或白名单映射，使用唯一字段打破并列；分页插件处理 LIMIT。复杂联表应核对 COUNT 的业务口径，自动改写不满足时显式定义计数 SQL。
- 在目标数据库验证分页的记录、顺序、计数、空页和页大小上限。切换 Starter 时补查默认启动、按 profile 装配，以及可执行 JAR 的依赖和 XML 加载。

## 业务资源与故障边界

Java 路径相对业务根包，资源路径相对 `src/main/resources/`。Redis 和搜索已预置客户端，业务适配按用例添加；MQ 规则在引入具体实现时适用。

| 组件 | 归属与约束 | 接入验收 |
| --- | --- | --- |
| MySQL | `mapper/` 放接口，`mybatis/<业务>/` 放自定义 XML，`db/migration/<业务>/` 放迁移。业务拥有表、索引和 SQL，Service 界定事务。 | 用目标引擎验证迁移、映射、过滤、唯一约束及写竞争；多个业务共用一个库时，验证各自迁移与查询。 |
| Redis | `cache/` 定义键空间、值格式、序列化版本、TTL 和权威数据源。说明提交后失效、可容忍陈旧时间、回源并发与故障策略。用于幂等或限流时另定原子性及失效行为。 | 验证命中、过期、回源和不可用时的用例结果。 |
| Elasticsearch | Java `search/` 放文档模型及读写适配，资源 `search/<业务>/` 放版本化 mapping、settings。定义文档 ID、别名、权威数据源、允许延迟及重复或乱序处理。 | 验证更新、重建、追平、别名切换与回退。 |
| MQ | `messaging/producer/` 发布，`messaging/consumer/` 调用用例，公开事件归发布方 `api/event/`。定义目的地、消费组、事件 ID、载荷版本、确认时机、重试上限和死信重放。 | 验证重复投递、提交后重试与死信恢复；可靠投递见[事务与并发](consistency.md)。 |

业务适配负责 SDK 类型，领域保持纯 Java。为远程操作限定超时、池容量、重试责任与预算；用低基数指标观察等待、回源、同步延迟或积压。依赖故障时，存活探针反映进程状态，就绪探针按仍可提供的服务判断。实际启用该组件的应用须验证配置加载。
