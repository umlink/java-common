# AccessCenter · 统一身份与权限管理中心

**v0.9 设计稿**　自研后端以 Java Common 主分支为基础，采用 Java 21、Spring Boot、MyBatis-Plus 与 MySQL 8.4 LTS（InnoDB）。进度见[阶段 0 开源选型](01-selection.md)。当前分支已包含 Java Common 模板，AccessCenter 业务模块、数据表和接口尚未实施。

## 开发入口

[AI 按任务选读](AGENTS.md) · [工程基线与模块依赖](engineering/project-structure.md) · [MySQL 表约定](database/conventions.md) · [双端启动与迁移](engineering/development.md#start) · [HTTP 契约](engineering/api-conventions.md) · [验证方法](engineering/testing.md)

[Admin 与 Runtime 的职责](02-architecture.md#apps) · [MyBatis-Plus 使用边界](engineering/development.md#sql) · [多实例一致性](runtime/events.md#delivery) · [独立升级与回退](runtime/security.md#rollout)

<a id="tasks"></a>

## 按任务读取

跨模块优先定位 [访问限制](database/tenants.md#holds) · [安装代次](database/applications.md#install) · [会话绑定](integration/authentication.md#context) · [管理恢复](runtime/security.md#recovery) · [版本分类](database/conventions.md#versions) · [时间边界](runtime/cache.md#time)。

先看对应行。仅当需要字段、时效或验收细节时跟进链接。各主题只在负责的文档定义，跨主题修改时同步检查相关契约和验收编号。

| 任务 | 主文档 | 按需补读 |
| --- | --- | --- |
| 决定复用或自研 | [选型](01-selection.md) | [架构和职责](02-architecture.md) |
| 确定当期做什么 | [交付顺序与指标](delivery/roadmap.md) | [验收用例](delivery/acceptance.md) |
| 配置发布 1A / 1B | [发布与转授边界](runtime/config-release.md#authority)、[三方对比](runtime/config-release.md#merge)、[重新应用](runtime/config-release.md#reapply) | [包与接口](integration/release-api.md)、[基线与事务](database/releases.md)、[候选实证](01-selection.md#atomic) |
| 判断能否进入应用或操作数据 | [授权规则](03-authorization.md) | [客户端和应用](database/applications.md)、[角色和转授](database/permissions.md) |
| 注册、登录、退出 | [身份和会话](integration/authentication.md) | [初始化和恢复](runtime/security.md) |
| 多租户并行、邀请与离开 | [租户成员](database/tenants.md) | [并行工作区](03-authorization.md)、[组织交接](database/organizations.md) |
| 用户字段、人员搜索和回显 | [用户表索引](database/users.md) | [目录 API](integration/directory-api.md)、[数据库约定](database/conventions.md) |
| 路由、菜单、按钮、Tab、行操作 | [前端](integration/frontend.md) | [清单、SDK 与后端接入](integration/backend.md) |
| 行范围、字段、导出 | [字段契约](integration/authorization-api.md#fields) · [判定语义](03-authorization.md#decision) | [共享 API](integration/backend.md#shared)、[异步任务](integration/backend.md#jobs) |
| 缓存与撤权 | [一致性等级](runtime/cache.md) | [事件和审计](runtime/events.md)、[授权事务](database/permissions.md#transaction) |
| 外部应用、企业登录、目录同步、Webhook | [第三方接入](integration/third-party.md) | [接入表](database/integrations.md) |

查表先用 `tgrep -F '## tenant_members ' docs/access-center/database/users.md` 等标题定位，读到下一同级标题即可。跨文档找定义可用 `tgrep '^## .*member_roles' docs/access-center/database`。

## 贯穿示例

张三在甲公司是订单经理，可以查看本部门及下级的订单，只能导出本部门订单。在乙公司他是普通成员，只能查看自己的订单。两个租户共用一个登录账号。张三进入 AIFlow 时，订单角色不产生任何授权。

从这个例子检查四件事。登录能否复用，权限能否隔离，数据范围能否按操作变化，撤销导出授权后旧会话能否继续导出。

## 按阶段验收

[通用验收](delivery/acceptance.md#cases) · [配置发布](delivery/acceptance.md#release) · [跨模块联动](delivery/acceptance.md#cross) · [双端工程验收](delivery/acceptance.md#engineering) · [MySQL 验收](delivery/acceptance.md#mysql)。按最早阶段和依赖选择用例。例如 `tgrep -F '| 1B |' docs/access-center/delivery/acceptance.md` 仅定位授权发布阶段新增项。执行前同时核对表末的分阶段复验说明。
