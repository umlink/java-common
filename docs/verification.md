# 验证与性能基线

## 本地与持续集成

Maven 命令在 `backend/` 下执行，Windows 下将 `sh ./mvnw` 换成 `.\mvnw.cmd`。容器验证脚本在仓库根目录用 POSIX Shell 运行。

| 验证 | 条件与命令 |
| --- | --- |
| 默认构建 | JDK 21，`sh ./mvnw clean verify`。无需中间件。 |
| 集成验证 | 准备[专用 MySQL 测试库](../README.md#mysql-集成测试)，运行 `sh ./mvnw -Pmysql-it clean verify`。合并与发布使用 `CI=true` 校验 MySQL 8.4。 |
| 容器验证 | Docker、BuildKit 和支持 `!reset` 和 `!override` 的 Compose，运行 `sh scripts/verify-containers.sh`。使用独立 Compose 项目、配置目录和临时 MySQL，不映射主机端口。结束后清理本次容器、卷和应用镜像。 |

按[测试职责](rule/modules.md#按功能组织测试)定位问题时，可在设置好上述专用库变量后选择一个集成测试类。运行 `sh ./mvnw -pl applications/platform-admin -am -Pmysql-it -Dit.test=AgentRequestIT verify` 会执行 Admin 及其依赖的常规测试，并只选择请求校验这一组集成测试。将类名替换为 `AgentCreationIT`、`AgentAuthorizationIT`、`AgentPersistenceIT` 或 `PackagedAdminIT`，可分别检查创建与幂等、鉴权、持久化或打包启动。[商品示例](../backend/examples/platform-product-demo/README.md)追加 Maven `-Pproduct-demo`，选择 `ProductCrudIT` 时同时开启 Agent 与商品，验证真实 JWT、分页、归属隔离和接口文档。完整验证时去掉筛选条件并从 `backend/` 构建全部模块。

[Verify 工作流](../.github/workflows/verify.yml)在面向 master 的 PR、master 推送或手动触发时运行。先用 `-Pproduct-demo` 验证模块、示例与专用 MySQL，再验证两端镜像。Maven 步骤故意提供冲突的 Spring 数据源和 Flyway 地址，防止集成测试重新继承部署环境中的数据库设置。若要强制阻止检查失败的合并，在仓库规则中将 `application` 和 `containers` 设为必需检查。

JaCoCo 的 HTML 入口分别在 `applications/platform-admin/target/site/jacoco-aggregate/index.html` 和 `applications/platform-h5/target/site/jacoco-aggregate/index.html`。CI 归档为 `jacoco-reports`。报告按应用汇总当前模块和直接依赖，统计 Maven 测试 JVM 内的执行数据。独立启动的 JAR 与容器没有挂载探针。两端共享部分模块，不叠加覆盖率。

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

[测量代码](../backend/applications/platform-admin/src/test/java/com/example/platform/admin/AgentCreationBaseline.java)复用打包后的 Admin、本地签名密钥与 HTTP 客户端。8 个工作线程预热 40 次，再各发 200 次不同键创建和同键重放。每次都校验 HTTP 201 和返回 ID，按组核对 ID 数及实际行数。测量会额外留下 241 条测试记录。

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
