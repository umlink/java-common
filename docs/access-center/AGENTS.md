# AccessCenter AI 开发入口

1. 先查[任务索引](README.md#tasks)对应行和[当期范围](delivery/roadmap.md)。核对实现、调用方和已有改动。仅评审时交付证据与结论。涉及复用、建表或启动端先看[选型结论](01-selection.md#result)，未决能力只做验证。
2. 通用 Java 规则见[仓库开发约定](../../AGENTS.md)和下表对应专题。AccessCenter 的应用职责与模板差异见[工程基线](engineering/project-structure.md#base)，按本分支的实际实现和阶段边界开发。
3. 修改时保留单一规则来源。变更业务语义同步专题、受影响调用方与[稳定验收编号](delivery/acceptance.md#cases)。按[验证矩阵](engineering/testing.md)交付结果、未验证项及升级影响，区分文档、样例、集成和生产证据。

| 触发任务 | Java Common 的 `docs/rule/` | AccessCenter 差异与联动 |
| --- | --- | --- |
| 拆分功能、增加启动端或依赖 | [modules.md](../rule/modules.md)、[domain.md](../rule/domain.md) | [模块归属](engineering/project-structure.md#modules)、配置、打包、架构测试 |
| Java 实现、命名 | [java-coding.md](../rule/java-coding.md) | 保持现有包边界与稳定资源编码 |
| 持久化、事务、并发 | [infrastructure.md](../rule/infrastructure.md)、[consistency.md](../rule/consistency.md)、[仓库 README](../../README.md) 的 MySQL 集成测试 | [MySQL 8.4 / InnoDB](database/conventions.md)、[迁移](engineering/development.md#sql)、[真实库验证](engineering/testing.md#mysql) |
| API 或流式文件 | [http-api.md](../rule/http-api.md)，流式文件另读 [streaming-files.md](../rule/streaming-files.md) | [契约](engineering/api-conventions.md)、OpenAPI、生成类型与调用方 |
| 身份与权限变更 | [security.md](../rule/security.md) | [授权模型](03-authorization.md)、清单、入口、版本、失效与前端绑定 |
| 日志、异步、审计 | [observability.md](../rule/observability.md) | [事件与审计](runtime/events.md) |
| 调整阶段 | 无 | 同步路线图、用例最早阶段和复验依赖 |
