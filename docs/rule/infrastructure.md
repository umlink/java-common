# 基础设施接入

## 配置与迁移

- [基础设施模块](../../backend/shared/platform-infrastructure/pom.xml)负责装配过滤和启用检查，客户端依赖由[应用选择](../../README.md#构建与启动)，优先由父 BOM 管理版本。MySQL、Redis、Elasticsearch 按 profile 装配，启用时检查客户端 Bean 注册和必需端点。客户端注册成功不代表远端可达。地址、凭据和启用示例见[本地 YAML](../../backend/config/application.example.yml)。业务专用适配依赖由使用方声明。
- 启动应用选择业务 profile，统一管理共享连接和认证参数。业务模块维护 SQL、Mapper XML 和自身业务参数。成组业务参数用模块前缀和 `@ConfigurationProperties` 校验。
- 按物理数据库指定唯一迁移责任方、稳定的 `spring.flyway.locations` 和全局版本序列。当前 Admin 库统一扫描 `db/migration/`，只放该库的正式迁移，新增模块使用独立子目录。引入外部 JAR 时检查同路径资源，示例留在 `db/examples/`。已发布迁移保留版本和校验和，升级前核对已有历史与新增表范围。按[升级与回退规则](consistency.md#数据库升级与回退)核对新旧版本。参见 [Admin 数据库迁移](../../README.md#admin-数据库迁移)。
- 优先复用 Spring 管理的连接池和客户端。确需多实例时，用独立属性前缀、命名 Bean、显式注入；多数据源明确各自的事务管理器、Mapper 和迁移范围。
- 升级 Boot 或修改装配开关时，核对[客户端和仓库扫描的自动配置入口](../../backend/shared/platform-infrastructure/src/main/java/com/example/platform/infrastructure/InfrastructureImportFilter.java)，用[装配测试](../../backend/shared/platform-infrastructure/src/test/java/com/example/platform/infrastructure/InfrastructureProfilesTest.java)验证默认关闭、单独启用及启用时缺少端点的行为。

## 对象存储

- 业务使用 [ObjectStorage](../../backend/shared/platform-storage/src/main/java/com/example/platform/infrastructure/storage/ObjectStorage.java)，SDK 和连接参数留在 `storage/s3`。默认不开启。使用 `platform.storage.enabled=true` 启用，不使用 `1`、`yes` 等别名。提供自定义 `ObjectStorage` Bean 时，内置适配器退让，替代实现自行管理配置和生命周期。[配置方式](../../README.md#对象存储)
- 先校验资源归属，再以服务端生成的相对键操作私有对象。上传须提供准确字节数和已验证的媒体类型，调用方关闭输入输出流。读取缺失对象抛出 `NoSuchFileException`，重复删除成功。签名 GET 仅授予 1 至 300 整秒有效期，签名链接按临时凭据保护，不入日志。
- 不在数据库事务内等待远端传输。上传结果不明时保留键以便核对或清理，数据库回滚不会删除对象。按用例验证授权、配额、失败清理和[真实存储读写](../verification.md#对象存储联调)。

## MyBatis-Plus 与分页

- [后端 POM](../../backend/pom.xml) 同版管理 Boot 4 Starter 和 `mybatis-plus-jsqlparser`。使用 MySQL 持久化的业务模块声明 Starter，使用分页的启动端声明解析器。同一应用使用一套 MyBatis-Plus 自动配置。
- 业务 profile 通过 `@MapperScan` 注册本模块接口。XML 在 `src/main/resources` 下与接口同包同名，namespace 使用接口全限定名，例如 [ProductMapper.xml](../../backend/examples/platform-product-demo/src/main/resources/com/example/platform/productdemo/mapper/ProductMapper.xml)。由 MyBatis 注册接口时加载，关闭业务时验证 Mapper 和语句均未注册。
- 普通单表 CRUD 优先用 `BaseMapper` 和 Lambda Wrapper。映射类型归业务持久化层，用 `@TableName` 显式声明对应表。确定主键策略、允许更新的字段及清空字段的语义。Service 负责资源授权与事务。幂等、锁和复杂查询等有专门语义的操作使用自定义 SQL。表结构由 Flyway 迁移管理。
- 接口查询按用例显式选列，使用 Lambda Wrapper 的 `select` 或 SQL 投影。只读取响应组装、授权和业务判断实际需要的值。仅用于数据库过滤、连接或排序的列通常无需返回。避免先查整行再裁剪 DTO，以及为未返回且用例不使用的关联数据追加查询。改动时核对实际查询的列和关联范围。
- 使用分页的 `SqlSessionFactory` 装配一条 Plus 拦截器链，分页放最后。Admin 启用 `admin-business` 时使用 MySQL 方言，单页上限 100。单次查询的 `IPage.maxLimit()` 优先于插件设置，覆盖值须为不超过插件上限的正整数。入参校验见 [HTTP 分页契约](http-api.md#分页接口)。
- 记录查询和 COUNT 使用相同的可见范围与业务筛选。排序字段由服务端固定或白名单映射，使用唯一字段打破并列；分页插件处理 LIMIT。复杂联表应核对 COUNT 的业务口径，自动改写不满足时显式定义计数 SQL。
- 在目标数据库验证分页的记录、顺序、计数、空页和页大小上限。切换 Starter 时补查默认启动、按 profile 装配，以及可执行 JAR 的依赖和 XML 加载。

## 业务资源与故障边界

Java 路径相对业务根包，资源路径相对 `src/main/resources/`。Redis 和搜索已预置客户端，业务适配按用例添加；MQ 规则在引入具体实现时适用。

| 组件 | 归属与约束 | 接入验收 |
| --- | --- | --- |
| MySQL | `mapper/` 放接口，资源目录按接口包路径放同名 XML，`db/migration/<业务>/` 放迁移。业务拥有表、索引和 SQL，Service 界定事务。 | 用目标引擎验证迁移、映射、过滤、唯一约束及写竞争；多模块同库验证各自迁移与查询。 |
| Redis | `cache/` 定义键空间、值格式、序列化版本、TTL 和权威数据源。说明提交后失效、可容忍陈旧时间、回源并发与故障策略。用于幂等或限流时另定原子性及失效行为。 | 验证命中、过期、回源和不可用时的用例结果。 |
| Elasticsearch | Java `search/` 放文档模型及读写适配，资源 `search/<业务>/` 放版本化 mapping、settings。定义文档 ID、别名、权威数据源、允许延迟及重复或乱序处理。 | 验证更新、重建、追平、别名切换与回退。 |
| MQ | `messaging/producer/` 发布，`messaging/consumer/` 调用用例，公开事件归发布方 `api/event/`。定义目的地、消费组、事件 ID、载荷版本、确认时机、重试上限和死信重放。 | 验证重复投递、提交后重试与死信恢复；可靠投递见[事务与并发](consistency.md)。 |

业务适配负责 SDK 类型，领域保持纯 Java。为远程操作限定超时、池容量、重试责任与预算；用低基数指标观察等待、回源、同步延迟或积压。依赖故障时，存活探针反映进程状态，就绪探针按仍可提供的服务判断。实际启用该组件的应用须验证配置加载。
