# 基础设施接入

## 配置与迁移

- 驱动、starter 和客户端在[后端 POM](../../backend/pom.xml) 声明，版本由父 BOM 与项目统一管理。MySQL、Redis、Elasticsearch 均按 profile 装配，启用时校验必需端点。地址、凭据和启用示例见[本地 YAML](../../backend/config/application.example.yml)。业务专用适配放在对应业务包。
- 应用选择业务 profile。业务包维护 SQL、Mapper XML 和业务参数，成组参数用模块前缀和 `@ConfigurationProperties` 校验。
- [迁移配置](../../backend/src/main/java/com/example/platform/infrastructure/InfrastructureSettings.java)按启用的业务选择 `db/migration/<业务>/`。显式设置 `spring.flyway.locations` 会跳过自动选择及部分模块的历史兼容设置。共用历史表时统一分配版本号，已发布迁移保留版本和校验和。
- 部署配置统一绑定同进程共享连接。优先复用 Spring 管理的连接池和客户端。确需多套时用独立属性前缀、命名 Bean 和显式注入。多数据源明确各自的事务管理器、Mapper 和迁移范围。
- 升级 Boot 或修改装配开关时，核对[自动配置包前缀](../../backend/src/main/java/com/example/platform/infrastructure/InfrastructureImportFilter.java)，用[装配测试](../../backend/src/test/java/com/example/platform/admin/InfrastructureProfilesTest.java)验证默认关闭、单独启用及启用时缺少端点的行为。

## Redis Key 规范与清单

- 按 `<namespace>:<模块>[:<版本>]:<资源>[:<标识>][:<用途>]` 命名。固定段用小写英文，多词用 `-`，层级用 `:`。版本仅用于区分不兼容的数据格式，保留现有 `v13` 和无版本的 `h5:auth`。
- [命名空间](../../backend/src/main/java/com/example/platform/infrastructure/RedisNamespace.java)为 1～64 个 ASCII 字母、数字或 `._:-`。不同环境使用不同前缀，例如 `demo:dev`。聊天配置为 `chat.redis-namespace`，默认读取 `CHAT_REDIS_NAMESPACE`。登录配置 `h5-auth.redis-namespace` 默认沿用聊天命名空间。改前缀会隔离原有会话、额度、事件流和准入开关。
- Key 由所属模块统一构造，调用方传业务参数。账号、地址和会话令牌使用摘要。同一 Lua 脚本操作的多个 Key 保留同一个 `{owner}` 标签，花括号是实际键名的一部分。
- 新增或变更 Key 时同步此表，明确读写方、数据类型、过期与释放方式。临时数据随写入设置 TTL。改名、改类型或改摘要算法前确认旧数据兼容和回退方式。

下表省略 `<namespace>:`。以 `demo:dev` 为例，按 `demo:dev:chat:v13:run:*` 查看对话事件流，按 `demo:dev:h5:auth:session:*` 查看登录会话。`<id>` 为任务 ID，`owner` 是[签发方与用户主体的摘要](../../backend/src/main/java/com/example/platform/chat/domain/ChatIdentity.java)。聊天配额由 [RedisChatQuota](../../backend/src/main/java/com/example/platform/chat/redis/RedisChatQuota.java) 管理，事件流由 [RedisChatEventStore](../../backend/src/main/java/com/example/platform/chat/redis/RedisChatEventStore.java) 管理，登录由 [H5SessionService](../../backend/src/main/java/com/example/platform/user/service/H5SessionService.java) 管理。

| Key | 类型与用途 | 有效期与清理 |
| --- | --- | --- |
| `chat:v13:admission` | String，生成与压缩准入 | 部署方设置 `OPEN` 或 `PAUSED`，应用只读，不修改 TTL。默认缺失时拒绝新调用 |
| `chat:v13:run:<id>` | Stream，增量与终态通知，最多 512 条 | 每次写增量续期 600 秒，写完成通知后 120 秒，其他终态通知后 60 秒。丢失时从 MySQL 恢复 |
| `chat:v13:account:{owner}:generation` | ZSet，生成并发名额 | 排队 30 秒加生成时限再加 15 秒，默认 165 秒。执行退出或排队终止时释放 |
| `chat:v13:account:{owner}:rate` | ZSet，生成频率 | 60 秒滑动窗口，回滚或重复命中时释放多余预留 |
| `chat:v13:account:{owner}:compaction` | ZSet，压缩并发名额 | 从申请起计 `chat.compaction.timeout`，默认 30 秒。未执行或执行退出时释放 |
| `chat:v13:account:{owner}:compaction-rate` | ZSet，压缩频率 | 独立的 60 秒滑动窗口，未使用的预留按受理结果释放 |
| `chat:v13:account:{owner}:subscription` | ZSet，SSE 订阅名额 | 令牌剩余时间与订阅时限取较短者，再加 5 秒。连接结束时释放 |
| `chat:v13:account:{owner}:upload` | ZSet，上传频率 | 60 秒滑动窗口，按时间移除 |
| `h5:auth:session:<hash>` | String，以令牌摘要索引用户 ID | 固定 7 天，退出或再次登录时删除原会话 |
| `h5:auth:limit:<hash>` | String，分别按地址、账号与地址的组合计数 | 首次计数起 60 秒，后续递增不续期 |

**ZSet 的成员有效期与 Key 过期时间分开管理。** 成员为任务、订阅或上传的唯一标识，分数是按 Redis 时间计算的到期毫秒时间戳。申请时原子清理过期成员并检查额度。表中时限针对成员。`rate` 和 `compaction-rate` 每次写入设置 60 秒加 1 毫秒的 TTL。其余 ZSet 在剩余 TTL 短于新成员有效期时，设置为新成员有效期加 1 秒。判断任务是否仍有名额须检查该成员，详见[准入与额度释放](../chat-v1.3.md#准入与额度释放)。

## MyBatis-Plus 与分页

- Boot 4 Starter 和 `mybatis-plus-jsqlparser` 同版管理。应用共用一套 MyBatis-Plus 自动配置，业务 profile 通过 `@MapperScan` 注册本模块接口。
- 自定义 XML 放在 `mybatis/<业务>/`，避开默认 `mapper/` 通配扫描。用 `classpath*:` 显式加载并保留其他模块路径。[Agent](../../backend/src/main/resources/agent-persistence.yml) 设置 `mybatis-plus.mapper-locations`，[Chat](../../backend/src/main/java/com/example/platform/chat/config/ChatConfiguration.java) 追加自己的路径。
- 普通单表 CRUD 优先用 `BaseMapper` 和 Lambda Wrapper。持久化类型用 `@TableName` 声明对应表。明确主键策略、可更新字段及清空语义。Service 负责授权和事务。幂等、锁和复杂查询用自定义 SQL，表结构由 Flyway 管理。
- 用 Lambda Wrapper 的 `select` 或 SQL 投影显式选列。只读取响应、授权和业务判断所需的值，过滤、连接和排序列通常无需返回。避免查整行再裁剪 DTO 或追加无用的关联查询。改动时核对实际选列和关联范围。
- 使用分页的 `SqlSessionFactory` 装配一条 Plus 拦截器链，分页放最后。当前在 `agent` profile 下使用 MySQL 方言，单页上限 100。单次查询的 `IPage.maxLimit()` 优先于插件设置，覆盖值须为不超过插件上限的正整数。入参校验见 [HTTP 分页契约](http-api.md#分页接口)。
- 记录查询和 COUNT 使用相同的可见范围与业务筛选。排序字段由服务端固定或白名单映射，使用唯一字段打破并列；分页插件处理 LIMIT。复杂联表应核对 COUNT 的业务口径，自动改写不满足时显式定义计数 SQL。
- 在目标数据库验证分页的记录、顺序、计数、空页和页大小上限。切换 Starter 时补查默认启动、按 profile 装配，以及可执行 JAR 的依赖和 XML 加载。

## 业务资源与故障边界

当前聊天和登录使用 MySQL 与 Redis。其他组件按需接入。Java 路径相对业务包，资源路径相对 `src/main/resources/`。

| 组件 | 归属与约束 | 接入验收 |
| --- | --- | --- |
| MySQL | 业务拥有表、索引和 SQL，Service 界定事务。 | 验证迁移、映射、过滤、唯一约束和写竞争。共库时验证各模块迁移与查询。 |
| Redis | 遵循 [Key 规范](#redis-key-规范与清单)，明确权威数据源、原子性和失效行为。 | 用真实 Redis 验证相关读写、过期、释放与不可用场景。 |
| 缓存 | 在业务 `cache/` 明确提交后失效、允许陈旧时间和回源限制。 | 验证命中、失效和并发回源。 |
| Elasticsearch | `search/` 维护适配，资源 `search/<业务>/` 维护版本化映射和设置。明确文档 ID、别名、数据来源和允许延迟。 | 验证重复和乱序更新、重建、追平、别名切换与回退。 |
| MQ | `messaging/producer/` 发布，`messaging/consumer/` 调用用例，发布方 `api/event/` 定义事件 ID 和载荷版本。明确目的地、消费组、确认时机和重试上限。 | 验证重复投递、提交后重试与死信恢复，见[事务与并发](consistency.md)。 |

远程操作限定超时、连接池容量和重试预算，指标使用低基数标签。验证启用配置和故障行为，区分[存活与就绪](../../README.md#按需启用基础设施)。
