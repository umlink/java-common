# Java 单体后端

以下路径相对 `backend/`。同时遵守[仓库约定](../AGENTS.md)。

- 保持一个 POM、一个启动类、一个应用进程。正式业务放在 `src/main/java/com/example/platform/modules/<业务>/`。按需建立 `web/<访问端>/`、`service/`、`domain/`、`mapper/`，不为未来功能创建占位包。新增业务先读[模块接入清单](../docs/rule/modules.md#模块接入清单)。
- 简单 CRUD 参考[商品](examples/product-demo/README.md)，幂等重放参考 [Agent](examples/agent-demo/README.md)，库存竞争、状态流转和多实例验证参考[交易](examples/transaction-demo/README.md)。正式代码、配置和迁移不依赖示例类或示例表。按[模块边界](../docs/rule/modules.md#模块化与可插拔设计)隔离示例，模板测试应允许新增业务接口与同名类。不得把示例构建作为正式镜像发布。
- 正式应用使用标准 `src/main/` 与 `src/test/`，共用一个 JAR 和镜像。基础设施适配器跟随所属能力放在 `infrastructure/`，通过运行期 YAML 按需启用。新增中间件先核对原生配置，避免另建源码根、构建变体或镜像开关。验证关闭时无客户端、开启时能装配、缺少必要配置时明确失败。
- 改 Maven 依赖、打包或应用装配时，在 `backend/` 运行 `.\mvnw.cmd clean verify`（macOS/Linux 用 `sh ./mvnw clean verify`）。涉及示例时另验示例构建。MySQL、合并和发布见[验证矩阵](../docs/verification.md)。
