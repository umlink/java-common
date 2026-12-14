# Java Common 开发约定

AI 默认负责前后端开发、验证、计数、进度汇报和任务维护。“怎么做”给方案与依据，“check”核实并报告，“开始实施”或“补上”执行已明确的范围。

## 工作原则

以**简单、清晰、高效、安全、可靠、务实**为准。

- **先核实。** 核对实现、调用方和契约，区分事实、风险与建议。保护工作树中已有改动，不擅自覆盖、还原或执行 `git stash`。涉及业务含义、权限、数据保留、费用或改动冲突时，先查证。仍有影响交付的歧义再请用户决定。
- **务实取舍。** 开发和评审时，结合发生概率、用户影响、恢复成本和长期维护成本决定是否处理。低频、影响轻微且能通过刷新或安全重试恢复的场景，可以接受短暂的显示偏差或功能降级，明确暂缓或舍弃，无需为此增加自动恢复逻辑。涉及安全、权限、数据完整性或重复计费的风险，不能仅因低频而忽略。
- **避免过度设计。** 按[业务职责](docs/rule/modules.md#模块化与可插拔设计)组织代码，优先复用。确有替换、复用或隔离需求才增加抽象。引入依赖须有具体用例、失败场景或实测瓶颈。
- **避免过度防御。** 在信任边界校验输入，由规则所有者保证业务约束。复用框架、事务和数据库保障，避免层层判空、吞错和无依据的重试或兜底。简化不能削弱授权、一致性或资源限制。

## 实施与交付

1. 简述改动和验证方式，以最小改动完整交付已授权范围。修缺陷先复现并定位根因，保留回归断言。性能优化在同等条件下测量前后差异。
2. 失败先查原因，修复后重验。遇阻继续可独立完成的部分。禁止弱化断言、屏蔽告警、跳过失败项或虚报通过。
3. 对照需求复核差异。区分静态、模拟、集成和真实环境结果，说明已有失败、未验证项与阻塞原因。计数注明对象、口径和依据。任务更新、提交、推送、合并和发布分别按授权执行。

前端和后端独立构建、部署和回滚。Java 和 Maven 命令在 `backend/` 下执行，H5 在 `frontend/h5/`，Compose 在 `deploy/`。修改同源路由时同步核对静态入口、网关、认证 Cookie 路径和后端路由，使用真实入口验证首段 SSE、资源加载和 API 404。

## 按改动验证

多项适用时合并验证，同一构建已覆盖的检查无需重复。

| 改动 | 验证入口 |
| --- | --- |
| 仅文档 | 对照实现、命令和配置，检查链接与锚点 |
| Java 逻辑 | 运行相关测试，涉及事务、幂等或并发时按[场景](docs/rule/consistency.md#验证)补验 |
| MySQL、Redis | 在隔离环境验证相关读写、约束、过期或释放。按业务选 [Agent](README.md#mysql-集成测试)、[聊天](README.md#双实例联调)或[登录](docs/h5-user-auth.md#验证) |
| 生成、SSE、恢复 | 后端做[双实例联调](README.md#双实例联调)，前端验证[消息展示与恢复](docs/chat-message-rendering-plan.md#验证入口) |
| H5 代码 | [检查与构建](frontend/h5/README.md#检查与构建)，交互变更另做[页面验收](frontend/h5/AGENTS.md#验收) |
| Maven 依赖、打包、应用装配 | 在 `backend/` 按[后端构建](README.md#构建与启动)执行 `clean verify` |
| 合并、发布 | 按 [CI](.github/workflows/verify.yml) 和 [MySQL 测试要求](README.md#mysql-集成测试)验证。发布对话功能时另核对[发布条件](docs/chat-v1.3.md#发布条件) |

## 按任务选读

只读相关主题。对外行为变化同步更新使用说明，重复规则改用链接。文档与实现不符时核对契约和测试。

| 任务 | 入口 |
| --- | --- |
| 对话、模型、附件、摘要 | [对话契约](docs/chat-v1.3.md) · [可选能力](docs/chat-v1.3.md#可选能力) |
| H5 页面、登录 | [前端](frontend/AGENTS.md) · [H5](frontend/h5/AGENTS.md) · [登录契约](docs/h5-user-auth.md) |
| 分层、模块、部署 | [模块与目录](docs/rule/modules.md) · [模块接入清单](docs/rule/modules.md#模块接入清单) |
| Java、领域、事务、并发、性能 | [Java 编码](docs/rule/java-coding.md) · [领域模型](docs/rule/domain.md) · [事务与并发](docs/rule/consistency.md) |
| 配置、迁移、Mapper、存储、Redis | [基础设施](docs/rule/infrastructure.md) · [Redis Key](docs/rule/infrastructure.md#redis-key-规范与清单) |
| HTTP、错误码、分页、SSE、文件 | [HTTP 契约](docs/rule/http-api.md) · [流式与文件接口](docs/rule/streaming-files.md) |
| 鉴权、可见范围、日志、脱敏 | [认证与授权](docs/rule/security.md) · [追踪与日志](docs/rule/observability.md) |
| 提交说明、暂存、提交、推送 | [Git 提交](docs/rule/git-commit.md) |

本地搜索 Windows 优先 `tgrep`，macOS/Linux 优先 `rg`。中间产物放 `docs/temp/`，正式文档不引用临时文件。交付前将必要结论写入正式文档、测试或任务单，只清理本次创建且已无用途的临时文件。
