# Java Common

Java 21 和 Spring Boot 4 模块化单体模板。一个后端 POM、一个启动类、一次构建产出一个可执行 JAR。默认启动不要求数据库、认证服务或对象存储。

[开发约定](AGENTS.md) · [模块接入清单](docs/rule/modules.md#模块接入清单) · [验证矩阵](docs/verification.md)

[AI 智能采购与库存管理助手 · 一期需求、设计与启动](docs/procurement/README.md)

## 项目架构

[backend/](backend/) 是完整的 Java 单体工程，[frontend/web/](frontend/web/) 是独立构建部署的采购工作台，[deploy/](deploy/) 存放部署编排。下表的 Java 包位于 `backend/src/main/java/com/example/platform/`。

| 路径 | 用途 |
| --- | --- |
| `modules/<业务>/` | 新业务在这里开始，按需增加 `web/admin`、`web/h5`、`service`、`domain`、`mapper` |
| [assistant、inventory、purchase](backend/src/main/java/com/example/platform/modules/) | Spring AI 只读工具与 OpenUI 对话、库存补货、采购确认与入库 |
| [common](backend/src/main/java/com/example/platform/common/) | 响应、错误码和路径契约 |
| [framework](backend/src/main/java/com/example/platform/framework/) | Web、认证、OpenAPI、异常与追踪 |
| [infrastructure](backend/src/main/java/com/example/platform/infrastructure/) | 数据库、分页、[对象存储与 S3 适配器](backend/src/main/java/com/example/platform/infrastructure/storage/)、中间件装配及配置校验 |
| [商品 CRUD](backend/examples/product-demo/README.md) | 完整的读写权限、资源归属、分页、增删改查示例 |
| [Agent](backend/examples/agent-demo/README.md) | 事务、并发幂等、跨实例重放、JWKS 轮换与故障恢复示例 |
| [交易](backend/examples/transaction-demo/README.md) | 库存扣减、下单幂等、取消补偿、双实例竞争和带负载停机 |

## 从模板开始

进入 `backend/`，先按下方命令验证默认启动。首个业务放在 `src/main/java/com/example/platform/modules/<业务>/`，测试放在 `src/test/java/` 的对应包。按[模块接入清单](docs/rule/modules.md#模块接入清单)接入权限、数据和接口。可直接使用 `product` 等业务名，保留 `examples/` 不影响正式打包。

## 构建与启动

在 `backend/` 下使用 JDK 21。Windows PowerShell 使用 `.\mvnw.cmd` 替换 `sh ./mvnw`。包含逗号的 Maven 或 Spring 参数用引号包裹。

```sh
sh ./mvnw clean verify
java -jar target/build/java-common-0.1.0-SNAPSHOT.jar
```

默认监听 8080。访问 `/actuator/health` 应返回 HTTP 200 和 `UP`。`liveness` 检查进程，`persistence` 开启后 `readiness` 还检查数据库。健康探针允许匿名 GET，部署时限制外部访问。

| 构建参数 | 输出目录 | 用途 |
| --- | --- | --- |
| 无 | `target/build/` | 正式应用，包含 Web、JWT、MySQL、Flyway、MyBatis-Plus、Redis、Elasticsearch 和 S3 |
| `-Pexamples` | `target/build-examples/` | 演示与旧 Agent 兼容构建 |

每种构建使用独立的 classes、测试报告和 JAR，避免切换选项时复用其他产物。不要将示例发布为正式模板。Windows 上遇到 `Unable to establish loopback connection`，先创建 `target` 目录，再将 `"-Djdk.net.unixdomain.tmpdir=$(Resolve-Path target)"` 传给 Maven 或放在 `java -jar` 的 `-jar` 前。

## 从旧单体升级

- 本分支的 `persistence` 会加载库存和采购的 V1、V2 迁移。升级前先核对数据库和 Flyway 历史，备份后再启动。工作台路由和模型另按[采购助手配置](docs/procurement/README.md)启用。演示数据只手动导入专用库。

- Maven、启动和示例命令改在 `backend/` 执行。原仓库根目录的 `config/application.yml` 不会自动合并到 `backend/config/application.yml`。切换前核对目标数据库、认证和已启用的功能。Compose 改在 `deploy/` 执行。

- 旧版 `target/java-common-*.jar` 路径已变更。更新部署脚本并保留旧包和配置供回滚。新正式包不含示例类、Mapper XML 或示例迁移。误启用 `agent`、`product-demo` 或 `transaction-demo` 会因缺少对应资源而启动失败。
- 继续运行 Agent 时先用 `-Pexamples` 构建，保留 `agent` 运行配置、原数据库和鉴权参数。兼容入口及 SQL 说明见 [Agent 升级](backend/examples/agent-demo/README.md)。生产镜像构建不复制示例，旧 Agent 容器部署须先准备独立的兼容 JAR 交付流程，再切换。
- Redis、Elasticsearch 和 S3 已随正式 JAR 交付。升级时移除旧的中间件构建参数，保留运行配置。
- JSON 请求拒绝重复字段、数字或布尔值冒充字符串。客户端按 OpenAPI 类型提交数据。

## Docker 部署

使用 BuildKit，在 `deploy/` 执行 `docker compose up -d --build`。Compose 只构建 `backend/`，将 `backend/config/` 只读挂载到 `/app/config`。容器用户 UID 10001 需能读取配置。`APP_PORT` 控制宿主机端口，容器内固定为 8080。通过 `docker compose ps` 核对健康状态，`docker compose down` 停止。

## 按需启用基础设施

在 `backend/` 下运行时，配置文件为 `backend/config/application.yml`。首次使用可从[配置样例](backend/config/application.example.yml)复制，已有文件请保留并核对差异。配置 `spring.profiles.active` 和对应连接参数。不要提交私有配置。各环境共用同一份正式 JAR 或镜像。修改运行配置后重启即可，未启用的客户端不会创建。

| 运行选项 | 行为 |
| --- | --- |
| `mysql` | 根据 `spring.datasource.*` 创建数据源，不自动执行迁移 |
| `persistence` | 包含 `mysql`，启用分页及 `db/migration` 正式迁移 |
| `procurement` | 包含 `persistence,admin`，开放采购工作台受控路由。模型按 `procurement.ai.enabled` 独立启用 |
| `admin` | 启用共享管理端 JWT 校验，需要 `admin.security.*`。权限由业务入口声明 |
| `redis` / `elasticsearch` | 分别配置 `spring.data.redis.*`、`spring.elasticsearch.uris` |
| `platform.storage.enabled=true` | 配置 [S3 兼容存储](docs/rule/infrastructure.md#对象存储) |
| `agent` / `product-demo` / `transaction-demo` | 需要示例构建，自动启用 `admin` 及 `persistence`，使用示例迁移 |
| `docs` | 启用接口文档，默认关闭 |

容量规划、按需压测和停机验收见[容量与恢复](docs/verification.md#容量与恢复)。业务增长后的缓存、消息、任务、分库和服务拆分取舍见[迭代与架构演进](docs/rule/modules.md#迭代与架构演进)。

## 接口文档

启用 `docs` 后，在受控环境访问 `/swagger-ui.html`、`/v3/api-docs` 或 `/v3/api-docs.yaml`。仅展示已装配的业务路由。文档不授予业务权限。公网入口应限制文档访问。

业务 JSON 包含 `code`、`message`、`data`、`traceId`。客户端按 HTTP 状态和业务码处理，响应头 `X-Trace-Id` 关联请求日志。详见 [HTTP 契约](docs/rule/http-api.md)。

## MySQL 集成测试

采购业务使用[独立测试库与验证命令](docs/procurement/run.md#验证)，设置 `PROCUREMENT_TEST_DB_*`。采购库与下方旧示例库的 Flyway 版本独立，不能混用。

在 `backend/` 下使用专用 MySQL 8.4 测试库，库名以 `_test` 结尾。仅为测试账号授予该库迁移和读写权限。设置 `AGENT_TEST_DB_URL`、`AGENT_TEST_DB_USERNAME`、`AGENT_TEST_DB_PASSWORD` 后执行：

```sh
sh ./mvnw "-Pexamples,mysql-it" clean verify
```

测试会迁移并写入样本记录，验证事务回滚、并发竞争、幂等重放、商品 CRUD、订单库存守恒、权限隔离和双实例停机恢复。打包测试通过临时 YAML 与本机公钥服务验证跨实例重放和故障恢复。CI 显式启用 `mysql-it`，`CI=true` 时还检查 MySQL 8.4 引擎版本。发布检查见[验证矩阵](docs/verification.md)。
