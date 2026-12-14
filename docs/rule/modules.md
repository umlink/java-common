# 模块与目录

[后端 POM](../../backend/pom.xml) 构建一个可执行 JAR。[PlatformApplication](../../backend/src/main/java/com/example/platform/PlatformApplication.java) 是唯一启动入口。后端路径相对于 `backend/`。Java 包位于 `src/main/java/com/example/platform/`，资源位于 `src/main/resources/`。

## 代码归属与依赖

- **访问端。** `admin/` 和 `h5/` 负责各自的路由、鉴权和 HTTP DTO。Controller 从认证上下文取操作者，将请求转为用例参数，响应只选可公开字段。页面路由由独立前端网关处理，SSE 连接与输出归 H5 接口层，前端源码在 [frontend/h5](../../frontend/h5/README.md)。
- **业务。** `agent/` 管理 Agent，`user/` 负责 H5 账号、登录会话和令牌签发，`chat/` 负责会话、生成任务、上下文和模型调用。跨业务只用提供方的公开契约，禁止调用另一业务的内部 Service、Mapper 或直接读写其表。
- **公共包。** `common/` 放稳定契约（如 `ApiResponse`），`framework/` 共享 Web 异常映射、认证响应和追踪，`infrastructure/` 按 profile 装配基础设施并校验端点。提取前明确调用方、规则所有者和兼容范围。公共包不得依赖访问端、具体业务或启动类。
- **Service。** 位于 `com.example.platform.<业务名>.service`，负责资源授权、数据加载、事务和用例编排。可依赖领域类型和 Mapper，禁止依赖 Controller、HTTP DTO 或 Web 类型。任务和消息入口复用用例，查询可返回投影。
- **领域与持久化。** `domain/` 仅依赖本业务领域类型和 Java 类型。Mapper 放在 `mapper/`，通用 CRUD 可只声明接口。自定义 SQL 的 XML 与接口同名，namespace 为接口全名，语句 ID 与方法同名。写入冲突由用例解释。

Service 默认使用具体类。授权、事务或依赖开始独立演进时再按职责拆分；同一事务内共同决定结果的步骤保持在一个用例中。目录先平铺，按实际需要增加查询、聚合、任务或外部适配包。测试包与源码对应。

## 聊天模块

- `service/` 按会话、生成、上下文、文件和模型组织。输入预算由 `service/model/PromptBudget` 统一计算，生成与摘要共用请求键规则。
- `provider/` 管理模型协议和供应商差异。文件用例校验归属与可用性，使用 [ObjectStorage](../../backend/src/main/java/com/example/platform/chat/storage/ObjectStorage.java) 读写、签名和清理。S3 客户端只在实现内使用。
- `redis/` 分别处理配额与事件流。订阅通过 `ChatSubscriptions` 获取业务事件，调用方不拼接 Redis 游标。终态以数据库为准。

## 模块化与可插拔设计

按业务能力和实际变化原因划分职责。小功能用内聚的方法、类或组件，主流程只编排必要步骤。协议、存储和供应商细节留在适配实现中。

- **替换。** 复用现有配置与装配，在接入处决定是否启用。有多实现、外部隔离或可选装配需求时才引入接口，不预建开关、空实现或插件框架。
- **停用。** 隐藏入口，停止该能力的外部调用和后台任务，保持无关功能可用。显式请求不可用能力时按契约报错，不静默丢弃输入、改变接收方或绕过授权。
- **验证。** 可选能力覆盖开启、关闭和失败路径，核对依赖、迁移和外部副作用。替换实现时复验共同契约。

## 共用业务模块

Admin 和 H5 各自校验路由权限，向同一公开用例传入可信操作者和业务参数。用例统一执行资源授权、业务规则和事务，访问端不复制业务判断。

## 部署与验证

应用从工作目录加载 `config/application.yml`。业务按 profile 启用，各访问端共用进程和端口。多实例部署使用同一个 JAR 或镜像。配置与数据库规则见[基础设施](infrastructure.md#配置与迁移)。

### 模块接入清单

1. 在对应业务下建包，通过启动入口扫描或显式导入。
2. 新增路由时，Controller 与鉴权复用[路由常量](http-api.md#路由与拦截)，验证本端权限及跨端拒绝。
3. 接入 MySQL 时核对 Mapper、迁移范围及 profile。数据库、装配和打包[按改动验证](../../AGENTS.md#按改动验证)。
4. 部署参数变化时验证外部 YAML 覆盖，网关变化时核对完整转发路径。

[架构测试](../../backend/src/test/java/com/example/platform/ModuleBoundariesTest.java)扫描整个应用的生产包，验证公共包依赖方向，以及 Controller/HTTP DTO 与持久化隔离、Service 与 HTTP 隔离、领域只依赖 Java 和本业务领域类型。顶层包之间不能循环依赖。Admin 与 H5 不能相互引用，跨业务调用仅允许提供方的公开 api 包。
