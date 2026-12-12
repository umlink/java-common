# 基础设施接入

## 配置与迁移

- 驱动、starter 和客户端在[根 POM](../../pom.xml) 声明，版本由父 BOM 与项目统一管理。MySQL、Redis、Elasticsearch 均按 profile 装配，启用时校验必需端点。地址、凭据和启用示例见[本地 YAML](../../config/application.example.yml)。业务专用适配放在对应业务包。
- 应用选择业务 profile。业务包维护 SQL、Mapper XML 和业务参数，成组参数用模块前缀和 `@ConfigurationProperties` 校验。
- [迁移配置](../../src/main/java/com/example/platform/infrastructure/InfrastructureSettings.java)按启用的业务选择 `db/migration/<业务>/`。显式设置 `spring.flyway.locations` 会跳过自动选择及部分模块的历史兼容设置。共用历史表时统一分配版本号，已发布迁移保留版本和校验和。
- 部署配置统一绑定同进程共享连接。优先复用 Spring 管理的连接池和客户端。确需多套时用独立属性前缀、命名 Bean 和显式注入。多数据源明确各自的事务管理器、Mapper 和迁移范围。
- 升级 Boot 或修改装配开关时，核对[自动配置包前缀](../../src/main/java/com/example/platform/infrastructure/InfrastructureImportFilter.java)，用[装配测试](../../src/test/java/com/example/platform/admin/InfrastructureProfilesTest.java)验证默认关闭、单独启用及启用时缺少端点的行为。

## MyBatis-Plus 与分页

- Boot 4 Starter 和 `mybatis-plus-jsqlparser` 同版管理。应用共用一套 MyBatis-Plus 自动配置，业务 profile 通过 `@MapperScan` 注册本模块接口。
- 自定义 XML 放在 `mybatis/<业务>/`，避开默认 `mapper/` 通配扫描。用 `classpath*:` 显式加载并保留其他模块路径。[Agent](../../src/main/resources/agent-persistence.yml) 设置 `mybatis-plus.mapper-locations`，[Chat](../../src/main/java/com/example/platform/chat/config/ChatConfiguration.java) 追加自己的路径。
- 普通单表 CRUD 优先用 `BaseMapper` 和 Lambda Wrapper。持久化类型用 `@TableName` 声明对应表。明确主键策略、可更新字段及清空语义。Service 负责授权和事务。幂等、锁和复杂查询用自定义 SQL，表结构由 Flyway 管理。
- 用 Lambda Wrapper 的 `select` 或 SQL 投影显式选列。只读取响应、授权和业务判断所需的值，过滤、连接和排序列通常无需返回。避免查整行再裁剪 DTO 或追加无用的关联查询。改动时核对实际选列和关联范围。
- 使用分页的 `SqlSessionFactory` 装配一条 Plus 拦截器链，分页放最后。当前在 `agent` profile 下使用 MySQL 方言，单页上限 100。单次查询的 `IPage.maxLimit()` 优先于插件设置，覆盖值须为不超过插件上限的正整数。入参校验见 [HTTP 分页契约](http-api.md#分页接口)。
- 记录查询和 COUNT 使用相同的可见范围与业务筛选。排序字段由服务端固定或白名单映射，使用唯一字段打破并列；分页插件处理 LIMIT。复杂联表应核对 COUNT 的业务口径，自动改写不满足时显式定义计数 SQL。
- 在目标数据库验证分页的记录、顺序、计数、空页和页大小上限。切换 Starter 时补查默认启动、按 profile 装配，以及可执行 JAR 的依赖和 XML 加载。

## 业务资源与故障边界

Java 路径相对业务根包，资源路径相对 `src/main/resources/`。Redis 已用于对话事件、配额和登录会话。缓存、搜索业务和 MQ 规则按需适用。

| 组件 | 归属与约束 | 接入验收 |
| --- | --- | --- |
| MySQL | 业务拥有表、索引和 SQL，Service 界定事务。 | 用目标引擎验证迁移、映射、过滤、唯一约束及写竞争。共库时验证各模块的迁移与查询。 |
| Redis | 定义键空间、值格式、序列化版本、TTL 和权威数据源。缓存放在 `cache/`，说明提交后失效、可容忍陈旧时间、回源并发与故障策略。幂等或限流须约定原子性及失效行为。 | 按用例验证过期、不可用及缓存命中与回源。 |
| Elasticsearch | Java `search/` 放文档模型及读写适配，资源 `search/<业务>/` 放版本化 mapping、settings。定义文档 ID、别名、权威数据源、允许延迟及重复或乱序处理。 | 验证更新、重建、追平、别名切换与回退。 |
| MQ | `messaging/producer/` 发布，`messaging/consumer/` 调用用例，公开事件归发布方 `api/event/`。定义目的地、消费组、事件 ID、载荷版本、确认时机、重试上限和死信重放。 | 验证重复投递、提交后重试与死信恢复；可靠投递见[事务与并发](consistency.md)。 |

业务适配负责 SDK 类型，领域保持纯 Java。为远程操作限定超时、池容量、重试责任与预算；用低基数指标观察等待、回源、同步延迟或积压。依赖故障时，存活探针反映进程状态，就绪探针按仍可提供的服务判断。实际启用该组件的应用须验证配置加载。
