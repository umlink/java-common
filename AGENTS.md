# Java Common 开发约定

- 定位入口、调用链和影响范围，先给简要方案。需求边界不清时确认，只修改当前任务涉及的行为。
- Windows 搜索优先 `tgrep`，Linux 优先 `rg`，工具不可用时用已有替代。
- 优先复用现有模块、框架和数据库约束。引入抽象或依赖前，指出具体用例、失败场景或实测瓶颈。
- 按影响验证。改 Maven 依赖、打包或跨模块装配时，从根目录运行 `.\mvnw.cmd clean verify`（macOS/Linux 用 `sh ./mvnw clean verify`）。合并和发布见 [MySQL 集成测试](README.md#mysql-集成测试)。

## 按任务选读

README 说明运行与使用，专题文档各自维护对应规则。多处需要同一约束时链接原文，只保留适用条件、做法和验证。只读任务涉及的主题。硬约束必须满足；默认做法可按用例调整；示例仅在对应需求出现时采用。

| 改动 | 规则 |
| --- | --- |
| 模块依赖、公共代码归属、分层或 Service 拆分 | [模块与目录](docs/rule/modules.md) |
| 新增业务模块、访问端接口或调整 Admin/H5 部署 | [模块接入清单](docs/rule/modules.md#模块接入清单) |
| Java 命名、常量、枚举、注释 | [Java 编码](docs/rule/java-coding.md) |
| 领域术语、聚合、状态流转、多入口复用 | [领域模型](docs/rule/domain.md) |
| 事务、幂等、并发、线程池、性能 | [事务与并发](docs/rule/consistency.md) |
| 中间件装配、本地配置、存储或消息适配、Mapper、CRUD、数据库分页 | [基础设施](docs/rule/infrastructure.md) |
| 路由、响应体、错误码、MVC 异常、分页接口 | [HTTP 契约](docs/rule/http-api.md) |
| SSE、文件上传下载、Excel 导出 | [流式与文件接口](docs/rule/streaming-files.md) |
| 认证、权限、租户或资源可见范围 | [认证与授权](docs/rule/security.md) |
| traceId、结构化日志、脱敏、审计、异步上下文 | [追踪与日志](docs/rule/observability.md) |
