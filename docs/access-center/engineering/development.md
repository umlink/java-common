# 工程实施

[工程布局](project-structure.md) · [接口约定](api-conventions.md) · [改动验证](testing.md)

<a id="start"></a>

## 初始化与本地启动

以下为实施要求。阶段 0 按[对照试验](../01-selection.md)运行。确认需要自研授权时，按[模板基线](project-structure.md#base)建立双端，其他选型结果只实施实际缺口。

1. 沿用 Maven Wrapper 和分端构建。复用 platform-infrastructure 的 mysql-connector-j、flyway-mysql、Spring 数据源与 `mysql` Profile。该 Profile 仅提供数据源，各端显式装配本域 Mapper 和 MyBatis-Plus。解除 Runtime 对 H5 可选构建开关的依赖。核对两份 JAR 内的驱动、XML 和认证配置，排除示例脚本。
2. 在 `backend/config/admin/`、`backend/config/runtime/` 分别提供无密钥的 `application.yml` 示例。声明环境、端口、认证来源、受众、数据库、连接上限、超时和任务开关。沿用 spring.datasource 配置，连接初始化校验 UTC 会话与严格 SQL 模式。分端注入凭据，必要配置缺失停止启动。前端仅接收公开值。
3. Compose 启动身份源与数据库，完成下方迁移后分别启动两个 JAR 和管理前端。按[管理员初始化](../runtime/security.md)认领。检查健康、登录、双端路由与拒绝路径。重启任一端不得重复初始化。
4. 在工程入口记录实测的构建、单端启动、检查及停止命令、回调地址和数据保留方式。当前未提供可执行脚本。

## 服务端实现

命名和领域模型按[通用规则](../AGENTS.md)执行。业务权限使用[资源清单](../integration/backend.md)的稳定编码，不从类名、路径或按钮文案推导。

- Controller 解析 DTO 并校验结构。将[已验证上下文](../integration/authentication.md#context)显式传给用例，服务端决定操作编码。跨线程、批量和重试均重新核对原作用域。
- 构造器注入。服务按业务动作命名，避免通用保存入口绕过授权或审计。使用可注入时钟，同次计算固定时间和版本，提交时按规则重新校验。
- SLF4J 记录 traceId、结果和耗时。Actuator 健康与 Micrometer 指标分开统计管理、鉴权和目录负载。限制管理端点访问，指标标签不放个人标识。业务留痕遵循[审计规则](../runtime/events.md)。

<a id="sql"></a>

## MyBatis-Plus 与 Flyway

- 普通单表 CRUD 使用 BaseMapper 和 Lambda Wrapper，限定列、可写字段与空值语义。Wrapper 只在本域持久化层构造，不接收外部列名或 SQL。页码分页复用 PaginationInnerInterceptor 与 DbType.MYSQL，校验上限和计数。游标查询另写稳定排序及续查条件。
- 受保护资源经具名方法访问。复杂关联、批量目录、授权、发布、幂等、锁及条件更新使用显式 Mapper SQL。XML 与 Mapper 同包同名，值用 `#{...}` 绑定，动态排序映射到固定列。列表、计数和导出使用相同可见条件。
- 按[数据作用域](../database/conventions.md)限定查询和关联。角色更新同时限制目标 ID、租户、应用、安装代次和原行版本，检查影响行数。零行先保护不可见对象，再处理可见版本冲突。仅凭主键、租户插件或乐观锁均不足以授权。行版本不能代替授权版本。
- 建表时按实际读写路径核对主键、必要的唯一约束和外键、可空性、索引以及并发写入条件。
- 各模块在 `src/main/resources/db/migration/<域>/` 维护 `V<全局版本>__<说明>.sql`。部署任务汇集全部已启用模块脚本，检查版本唯一并以独立 DDL 账号执行一次 Flyway，统一历史表。失败阻止新版本接流量。运行端关闭自动迁移且无 DDL 权限。已执行脚本不可改，外部产品库按其自身方式升级。 MySQL 的[部分 DDL 会隐式提交](https://dev.mysql.com/doc/refman/8.4/en/implicit-commit.html)。迁移失败先核对实际结构和历史，清理或补齐已落地步骤后再验证，不能假设整个脚本已回滚。建表与业务发布分开。

## 数据库权限

Admin 账号只写已启用的业务表。Runtime 使用独立账号与连接池，按用例授予必要只读投影，决策日志经独立日志出口留痕，不授予授权写权限。Open 沿用受限读取，Worker 仅获任务所需操作。写入口、Mapper 装配和数据库权限三处均需验证。

## 写事务

Admin 写用例统一使用 Spring 事务，事务管理器和各模块 Mapper 使用同一数据源。参与同一次写入的公开操作加入外层事务，覆盖需回滚的受检异常，避免自调用绕过代理。不能以跨端 HTTP、异步分步写入或模块各自提交替代本地事务。

授权写入遵守[授权事务](../database/permissions.md#transaction)，发布额外遵守[锁顺序和提交范围](../database/releases.md#commit)。提交后投递，回滚后的失败审计独立写入。外部 HTTP 调用不能加入本地事务，外部权威端采用[已验证的原子切换](../01-selection.md#atomic)。

## 管理端实现

按功能组织页面、请求和组件，通过生成类型调用 API。查询键含工作区作用域及影响结果的筛选条件。变更成功后刷新受影响查询，冲突时保留输入并重新预览。页面处理加载、空数据、无权和失败状态。切换与撤权按[前端接入](../integration/frontend.md)处理。
