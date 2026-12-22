# 01 开源选型与验证

[返回目录](README.md) · [下一篇：系统架构](02-architecture.md)

## 选型顺序

先对照 Casdoor 与 Keycloak，按缺口扩展候选。Java Common 只限定[自研工程](engineering/project-structure.md)的组织方式。候选产品保留原生技术栈和数据库。

先验证成品，再决定扩展。以下能力与许可证来自前期公开资料调研，未做本地功能验收。正式使用前核对选定版本、镜像、依赖、各功能的自托管可用性和许可条件。

| 候选及官方资料 | 仓库标示许可 | 优先验证的能力 | 需要补证 |
| --- | --- | --- | --- |
| [Casdoor](https://github.com/casdoor/casdoor) · [Casbin API](https://casdoor.ai/docs/permission/exposed-casbin-apis/) | Apache-2.0 | 一体化管理、组织、角色、策略判定 | 跨组织身份、应用隔离、业务管理员配置成本 |
| [Keycloak](https://github.com/keycloak/keycloak) · [授权服务](https://www.keycloak.org/docs/latest/authorization_services/) | Apache-2.0 | OIDC、SSO、身份源、会话、资源及策略 | 是否直接复用授权服务，部门数据范围如何映射 |
| [Logto](https://github.com/logto-io/logto) · [RBAC](https://docs.logto.io/authorization/role-based-access-control) | MPL-2.0 | 现代应用登录、组织角色、API 权限 | 自托管功能边界和企业组织模型 |
| [ZITADEL](https://github.com/zitadel/zitadel) · [组织委托](https://zitadel.com/docs/guides/manage/console/organizations-overview) | AGPL-3.0 | B2B 多租户、委托管理 | 修改、部署及许可要求 |
| [MaxKey](https://github.com/dromara/MaxKey) | Apache-2.0 | 企业身份接入和单点登录 | 现有身份源适配、业务授权缺口 |
| [OpenFGA](https://github.com/openfga/openfga) | Apache-2.0 | 工作空间、文档、知识库共享和继承 | 关系同步、列表过滤和撤权一致性 |
| [Casbin](https://github.com/casbin/casbin) | Apache-2.0 | 应用内策略执行 | 策略分发、缓存和管理后台由谁承担 |

OpenFGA 与 Casbin 是授权组件。只有出现相应需求才单独评估。

## 对照试验

1. 固定相同硬件、测试人员、身份数据和业务接口。记录产品版本、镜像摘要、配置差异、驻留内存及启动耗时。
2. 接入样例 A 使用 React + NestJS，样例 B 使用 Vue + Spring Boot。两边都声明同名权限，使用不同 API 受众。两者只通过 HTTP 接入，不依赖中心内部 Java 类。
3. 建立甲乙两个租户、父子部门、跨租户成员、租户管理员和禁用成员。准备本人、同部门、下级部门、其他部门及其他租户各一条订单。
4. 依[阶段 0](delivery/roadmap.md)对候选使用同一批夹具。区分样例模拟与产品真实写入证据，保留脱敏结果、决策编号、撤权时间与配置步骤。
5. 将每项能力标为原生、配置、外部适配、修改上游或未满足。估算首次开发、每个新项目接入和版本升级三类成本。

按[验收表](delivery/acceptance.md#cases)筛选阶段 0，含双窗口和分阶段复验中的样例撤权。人员回显与控件按各自阶段验证。

<a id="atomic"></a>

## 发布能力实证（T85）

用候选产品真实接口导出带稳定编码、授权来源和关联规则的最小样例，再写入隔离目标。测试并发修改、第二项失败、提交后响应丢失、重试及缓存失效。持续读取目标授权，必须只见完整旧版或完整新版，不能短暂扩权。验证提交结果能重查、审计与版本基线能恢复，不以管理 API 存在代替实测。

可接受单事务或原子版本切换。后者要求权威端可按发布 ID 查证当前版本，切换结果不明时冻结后续发布，对账后幂等补齐本地记录和事件。若无法证明该能力，候选仅用于已通过的范围或认证，P0 所需业务授权改由可满足事务要求的单一来源维护。不得以事后补偿替代原子可见性。

## 决策规则

- 隔离、服务端访问控制、撤权、管理员授权上限和变更审计是必要条件。仅隐藏按钮不能视为通过。
- Casdoor 满足必要条件且所需发布类型通过 T85 时优先直接复用，AccessCenter 只提供接入契约、工具和缺失能力。
- 若业务授权需要频繁修改上游，考虑 Keycloak 管理身份，由 AccessCenter 统一维护业务授权。先验证 Keycloak 原生授权能力，选择单一决策来源。
- 若首批产品只需要 SaaS 组织和角色，补测 Logto。若出现复杂资源共享，再评估 OpenFGA。
- 若候选都未通过，逐项记录缺口、风险、补齐成本和验证方法。未经验证不宣布选型完成。

<a id="result"></a>

## 选型结论（待实测）

实测后在本节按能力记录产品及版本、用例与证据、单一权威来源、自研缺口、适配成本、迁移与退出办法。身份和业务授权分别下结论。产品通过的范围直接复用，仅对缺口实施适配或自研。 分别标明管理写入、运行时读取和失效通知由谁提供。全量复用时保留必要的接入适配和验证，避免搭建空应用或影子授权库。

若候选无法承担 P0 发布，先用隔离的 MySQL 8.4 LTS（InnoDB） 与 MyBatis-Plus 验证自研最小提交路径，再决定该范围归属。自研路径也执行 T85，不能用本地事务结果证明外部产品通过。
