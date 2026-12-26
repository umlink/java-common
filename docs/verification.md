# 验证与性能基线

## 本地与持续集成

Maven 命令在 `backend/` 下执行，Windows 下将 `sh ./mvnw` 换成 `.\mvnw.cmd`。容器验证脚本在仓库根目录用 POSIX Shell 运行。

| 验证 | 条件与命令 |
| --- | --- |
| 默认构建 | JDK 21，`sh ./mvnw clean verify`。无需中间件。 |
| 交易领域规则 | `sh ./mvnw -Ptransaction-demo -pl examples/platform-transaction-demo -am test`。不连接数据库，覆盖状态转换、重放参数、数量及编码边界。 |
| 依赖裁剪 | 从仓库根目录执行 `python3 scripts/verify-modularity.py`。在临时副本验证四种单组件 H5 和 MySQL + Redis H5 的实际 JAR。随后移除 Agent，在没有 `examples/` 目录时构建仅 MySQL 的 Admin 并检查制品，再复制保留的示例并运行其常规测试。 |
| 集成验证 | 准备[专用 MySQL 测试库](../README.md#mysql-集成测试)，运行 `sh ./mvnw -Pmysql-it clean verify`。合并与发布使用 `CI=true` 校验 MySQL 8.4。 |
| 容器验证 | Docker、BuildKit 和支持 `!reset` 和 `!override` 的 Compose，运行 `sh scripts/verify-containers.sh`。使用独立 Compose 项目、配置目录和临时 MySQL，不映射主机端口。结束后清理本次容器、卷和应用镜像。 |

按[测试职责](rule/modules.md#按功能组织测试)定位问题时，可在设置好上述专用库变量后选择一个集成测试类。运行 `sh ./mvnw -pl applications/platform-admin -am -Pmysql-it -Dit.test=AgentRequestIT verify` 会执行 Admin 及其依赖的常规测试，并只选择请求校验这一组集成测试。将类名替换为 `AgentCreationIT`、`AgentAuthorizationIT`、`AgentPersistenceIT` 或 `PackagedAdminIT`，可分别检查创建与幂等、鉴权、持久化或打包启动。[商品示例](../backend/examples/platform-product-demo/README.md)追加 Maven `-Pproduct-demo`，选择 `ProductCrudIT` 时只开启商品接口和文档，验证真实 JWT、分页、归属隔离和接口文档。完整验证时去掉筛选条件并从 `backend/` 构建全部模块。

[Verify 工作流](../.github/workflows/verify.yml)在面向 master 的 PR、master 推送或手动触发时运行。先验证默认构建，再在同一工作目录验证保留的示例和 `h5-middleware`。示例全部移除后，第二次构建只验证带中间件的 H5 及其依赖。检查正式包不含示例、精简 H5 不含业务和中间件，再验证[依赖裁剪](../scripts/verify-modularity.py)与两端镜像。Maven 步骤故意提供冲突的 Spring 数据源和 Flyway 地址，防止集成测试重新继承部署环境中的数据库设置。若要强制阻止检查失败的合并，在仓库规则中将 `application` 和 `containers` 设为必需检查。

在仓库根目录执行 `python3 scripts/verify-modularity.py --demo-profiles` 可查看 CI 选择的示例。保留两个、仅商品、仅交易、全部移除时，应分别输出 `product-demo,transaction-demo`、`product-demo`、`transaction-demo`、空行。示例 POM 与后端、Admin 同名 profile 的存在情况不一致时，检查失败。按[独立移除业务](rule/modules.md#独立移除业务)同步清理注册。

联合构建的集成测试共用专用测试库。执行交易迁移 V2.1 后，只加载 V1 或 V1、V2 的测试上下文可能提示库版本较新。核对 `flyway_schema_history` 和当前构建的脚本范围，确认各迁移成功、版本和校验和一致。正式库出现此提示时应先排查错误连接或部署版本，勿删除历史记录或关闭校验。

JaCoCo 的 HTML 入口分别在 `applications/platform-admin/target/site/jacoco-aggregate/index.html` 和 `applications/platform-h5/target/site/jacoco-aggregate/index.html`。CI 还收集对应可选构建目录下的报告，统一归档为 `jacoco-reports`。报告按应用汇总当前模块和直接依赖，统计 Maven 测试 JVM 内的执行数据。独立启动的 JAR 与容器没有挂载探针。两端共享部分模块，不叠加覆盖率。

## 数据库隔离

Admin 集成测试只从 `AGENT_TEST_DB_URL`、`AGENT_TEST_DB_USERNAME` 和 `AGENT_TEST_DB_PASSWORD` 读取测试库连接，库名须以 `_test` 结尾。测试启动 Spring Boot 时先移除系统环境和 JVM 属性来源，防止 `JAVA_TOOL_OPTIONS` 中的 Hikari、Flyway 或外部配置参数重定向连接。打包测试启动的子进程使用单独的环境和工作目录。

独立启动商品或交易示例时，示例 YAML 将 `admin.database.required-url` 设为 `DEMO_DB_URL`。数据源、Hikari 和 Flyway 的 JDBC 地址必须与它完全一致。指定专用地址时不允许通过 JNDI、其他数据源实现、驱动附加属性、catalog、schema 或连接初始化 SQL 切换目标。账号和连接池大小可独立配置。正式 Admin 默认不指定专用地址。

在 `backend/` 运行 `sh ./mvnw -pl applications/platform-admin -am "-Pproduct-demo,transaction-demo" "-Dtest=DatabaseIsolationTest,DatabaseTargetConfigTest" -Dsurefire.failIfNoSpecifiedTests=false test` 可验证来源隔离、两个示例的地址冲突和正式配置兼容性，无需启动数据库。已裁剪示例时移除对应的 Maven profile。

## 对象存储联调

默认构建覆盖开关、配置校验、替代实现和本地签名。修改 S3 适配时，另用隔离的 S3 兼容服务验证真实网络请求。测试只访问 `127.0.0.1:49186`，使用专用测试账号，通过随机桶名隔离并在结束时清理。勿复用业务数据目录或凭据。

在空的临时目录启动 RustFS，保持进程运行。以下示例使用 POSIX Shell，Windows 可设置同名环境变量后运行 `rustfs.exe ./data`。

```sh
mkdir data
RUSTFS_ADDRESS=127.0.0.1:49186 RUSTFS_CONSOLE_ENABLE=false \
RUSTFS_ACCESS_KEY=fixture RUSTFS_SECRET_KEY=fixture-secret rustfs ./data
```

在另一个终端进入 `backend/`，运行 `sh ./mvnw -pl shared/platform-storage -Dtest=S3ObjectStorageIT test`。验证流式上传和读取、匿名访问拒绝、签名下载、缓存头、删除和缺失对象。结束后停止测试实例。

## 创建接口基线

使用上述专用测试库，运行 `sh ./mvnw -Pmysql-it -Dagent.baseline=true clean verify`。首次测量使用空库，复测保持相同的数据规模、JDK、机器负载与 MySQL 资源配置。

[测量代码](../backend/applications/platform-admin/src/test/java/com/example/platform/admin/agent/AgentCreationBaseline.java)复用打包后的 Admin、本地签名密钥与 HTTP 客户端。8 个工作线程预热 40 次，再各发 200 次不同键创建和同键重放。每次都校验 HTTP 201 和返回 ID，按组核对 ID 数及实际行数。测量会额外留下 241 条测试记录。

控制台输出每组吞吐量和 P95、P99。吞吐量按整批耗时计算，延迟从发起请求计至收完响应，取升序样本的最近秩。单轮数据用于定位回归，不能据此承诺线上容量。

### 本地参考样本

以下为目录调整及引入对象存储前的历史基线。制品大小、耗时和内存均对应当时的实现。

2026-12-13，Apple M1、16 GiB、Temurin 21.0.13.1，MySQL 8.4.13 运行在本机 Docker，限制为 2 CPU 和 1 GiB。使用空的专用测试库执行完整集成验证并开启测量。机器上同时有其他构建，以下结果只作为这一环境的记录。

| 场景 | 请求数 | 新增行 | 请求/秒 | P95 | P99 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 不同键创建 | 200 | 200 | 402.6 | 26.45 ms | 28.68 ms |
| 同键同参 | 200 | 1 | 283.3 | 33.98 ms | 37.74 ms |

默认构建用时 24 秒，包含集成验证和接口测量的构建用时 106 秒。各配置依次独立启动 JAR 三次，计时从创建进程至就绪探针首次返回 200 且状态为 UP。就绪后第 2、3、4 秒用 `ps -o rss=` 取进程驻留内存中位数。下表列出三次启动的中位数与范围，内存为启动后短时采样。

| 配置 | 就绪耗时（秒） | RSS（MiB） |
| --- | ---: | ---: |
| Admin 默认 | 6.05（4.98–6.86） | 249.7（186.8–274.0） |
| H5 默认 | 7.76（7.28–9.26） | 273.1（270.9–274.9） |
| Admin 启用 Agent，已迁移 | 10.11（9.99–10.16） | 230.5（205.1–291.7） |

Admin 和 H5 的 JAR 分别为 72.4 MiB 和 67.8 MiB，内含 147 和 134 个依赖 JAR。两端各自打包的 MySQL 驱动、Flyway、Lettuce、Spring Data Redis、Elasticsearch Java 和 Spring Data Elasticsearch 文件合计约 22.3 MiB。这些历史数据不能直接用于推算当前内存。H5 精简版与 `-Ph5-middleware` 版应在相同 JDK、构建参数和测试环境下分别测量。

## 故障与观测

- Admin 启用 Agent 时，数据库不可达或已应用的迁移校验不一致应阻止启动。运行期间中断 MySQL，就绪探针应为 503、存活探针为 200，恢复连接后就绪探针回到 200。
- 使用 `http.server.requests` 的方法、路由模板、状态区分请求耗时和错误。创建冲突可结合状态 409 与访问日志的 `IDEMPOTENCY_KEY_REUSED` 核实。按 traceId 对照响应、请求日志和异常定位信息。
- 查看 `jvm.memory.used`、GC 事件以及 `hikaricp.connections.acquire` 和连接等待量。排查 SQL 耗时时，在数据库侧按语句摘要查看执行次数、耗时和错误数。应用默认仍只公开健康探针。

## 容量与恢复

先考虑业务时限、允许的错误率、数据规模和并发分布，再选[部署参数](../backend/config/application.example.yml)。示例数值只用于起步。最大同时运行副本数包含滚动发布期间的新旧实例，乘以每实例连接池上限后，加上其他应用及运维预留，不能超过数据库可用连接预算。

- 分别限制建立连接、连接池等待、数据库通信、SQL 执行及锁等待。JDBC URL 示例以毫秒为单位。池等待、业务执行、远程调用及可能的重试共同占用请求时限。HTTP 连接超时不限制整个用例时长。让应用有时间在网关超时前返回明确结果。
- 优先观察请求吞吐、P95/P99、失败类别、线程队列、GC、数据库连接等待、慢 SQL 和锁竞争。使用 Actuator/Micrometer 的 `http.server.requests`、`hikaricp.connections.*`、`jvm.*` 等已有指标。按部署平台接入受控采集，默认只开放健康探针。禁止用订单号、用户 ID 等高基数值作标签。
- 按[MySQL 集成测试](../README.md#mysql-集成测试)准备独立可丢弃的测试库。在 `backend/` 手动运行[压测程序](../backend/examples/platform-transaction-demo/src/it/java/com/example/platform/admin/OrderLoadBaseline.java)，普通 CI 不执行该程序。

```sh
sh ./mvnw "-Ptransaction-demo,mysql-it" "-Dit.test=OrderLoadBaseline" verify
```

本机回环 HTTP，真实 MySQL，单节点、连接池上限 2。先预热 20 次，再以 1、4、12、1 个客户端逐级运行，每级 120 个请求，20% 使用同一个已提交的键。每级重置为新的 SKU。`OrderLoad` 行输出请求吞吐、端到端耗时、错误率、采样连接峰值、排队峰值及平均取连接耗时，并按实际订单核对库存守恒。吞吐包含重放。短时采样可能错过峰值，不能外推生产容量。

复测固定机器、JDK、数据量、日志及数据库配置。记录何时开始排队，吞吐是否继续上升，降载后错误率、排队数和尾延迟是否恢复。发布前按真实读写比例、热点、持续时间和目标环境另测。出现数据错误立即停止，延迟或错误率超标时撤销本次调参或扩容并复测。

### 多实例和停机

[双实例测试](../backend/examples/platform-transaction-demo/src/it/java/com/example/platform/admin/OrderClusterIT.java)在同一 JVM 启动两个独立 Spring 上下文、HTTP 监听器和连接池。用数据库行锁让请求重叠，验证争抢最后一件库存、同键只扣一次、一个池耗尽时另一实例可用，以及关闭监听后在途订单完成、另一实例重放成功。

部署时先摘流，再发送 SIGTERM。容器退出宽限期应覆盖摘流、各关闭阶段及余量。[Compose](../deploy/compose.yaml)设置 45 秒，示例配置每个关闭阶段允许 20 秒。按实际后台任务和长请求调整。在真实入口验证新流量转移、在途结果可查、进程按时退出和重启后就绪。失败时暂停发布并恢复可用副本，避免直接重发结果未知的写入。
