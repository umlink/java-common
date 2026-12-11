# Java Common 开发约定

- 分析或评审时报告发现与依据。实施前定位文件、调用链和影响范围，先给简要方案，按最小范围修改。需求边界不清，或不同解释会改变对外契约、数据或权限时，先确认。
- Windows 搜索优先 `tgrep`，Linux 优先 `rg`，工具不可用时用已有替代。
- 优先复用现有模块、框架和数据库约束。引入抽象或依赖前，指出具体用例、失败场景或实测瓶颈。
- 行为变更运行受影响用例的测试。改 Maven 依赖、打包或跨模块装配时，从根目录运行 `.\mvnw.cmd clean verify`（macOS/Linux 用 `sh ./mvnw clean verify`）。MySQL 改动、合并和发布见 [MySQL 集成测试](README.md#mysql-集成测试)。
- 仅改文档时核对涉及的实现、命令、配置键、链接和锚点。交付时说明实际验证结果，以及受环境限制的项目。

## 按任务选读

按改动选读下表，跨主题时合并适用规则。“必须 / 禁止”限定在所述场景；“默认 / 优先”允许按用例调整；示例只解释当前场景。仅在任务涉及对应能力时引入依赖、配置和验收项。

README 描述可用能力和运行方式，专题文档维护规则及其验证条件。对外行为变化时同步更新使用说明；同一规则在其他位置链接原文。发现文档与实现不符时核对契约和测试，区分实现缺陷与文档过时。

| 改动 | 规则 |
| --- | --- |
| 模块依赖、公共代码归属、分层或 Service 拆分 | [模块与目录](docs/rule/modules.md) |
| 新增业务模块、改变启动端装配或部署 | [模块接入清单](docs/rule/modules.md#模块接入清单) |
| Java 命名、常量、枚举、注释 | [Java 编码](docs/rule/java-coding.md) |
| 领域术语、聚合、状态流转、多入口复用 | [领域模型](docs/rule/domain.md) |
| 事务、幂等、并发、线程池、性能 | [事务与并发](docs/rule/consistency.md) |
| 中间件装配、本地配置、存储或消息适配、Mapper、CRUD、数据库分页 | [基础设施](docs/rule/infrastructure.md) |
| 新增或变更 HTTP 接口、响应体、错误码、分页 | [HTTP 契约](docs/rule/http-api.md)；改访问权限时同读[认证与授权](docs/rule/security.md) |
| SSE、文件上传下载、Excel 导出 | [流式与文件接口](docs/rule/streaming-files.md) |
| 认证、权限、租户或资源可见范围 | [认证与授权](docs/rule/security.md) |
| traceId、结构化日志、脱敏、审计、异步上下文 | [追踪与日志](docs/rule/observability.md) |
| 生成提交说明、暂存或提交 Git 变更 | [Git 提交](docs/rule/git-commit.md) |
