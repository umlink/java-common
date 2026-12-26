# 验证矩阵

在 `backend/` 中使用 JDK 21 执行 Maven 命令，在 `deploy/` 执行 Compose 命令。Windows 将 `sh ./mvnw` 替换为 `.\mvnw.cmd`。命令有重叠时复用同一版本已通过的结果。

| 变化 | 最小验证 |
| --- | --- |
| 文档或规范 | 对照实现、命令、链接和锚点，核对示例与正式构建的边界 |
| 通用代码、架构、装配 | `sh ./mvnw clean verify`，确认默认产物独立，未启用中间件也能启动 |
| 业务、示例和契约 | `sh ./mvnw -Pexamples clean verify`，核对 ArchUnit、HTTP 及生成的 OpenAPI |
| 中间件 | 在同一正式构建上验证默认关闭、显式启用及配置错误，检查可选客户端的装配和退出清理 |
| 数据迁移、事务、幂等、JWT、组合装配 | 使用[隔离测试库](../README.md#mysql-集成测试)运行 `sh ./mvnw "-Pexamples,mysql-it" clean verify` |
| 容器与发布 | 复核[工作流](../.github/workflows/verify-monolith.yml)，实际构建镜像，验证只读 YAML、非 root 进程、健康探针、路由和鉴权。确认回滚产物可用 |

在 `backend/` 下执行 `sh ./mvnw -Pexamples -Dtest=ExampleCompositionTest,ExampleDatabaseConfigTest clean test`，可在不连接数据库的情况下验证现有示例组合及地址冲突。CI 另用临时副本逐个移除示例，重新编译剩余测试并验证组合。裁剪和沿用旧库的要求见[独立移除示例](rule/modules.md#独立移除示例)。

## 发布检查

- 在正式 JAR 的 `BOOT-INF/classes/` 下，按[示例专用包](rule/modules.md#模块化与可插拔设计)、`infrastructure/examples/`、`examples/` 和 `db/examples/` 检查示例类、Mapper XML、配置及迁移。CI 检查正式 JAR，构建默认生产镜像并通过 HTTP 检查就绪状态，然后通过组合构建验证示例。未带示例的 JAR 指定示例 profile 必须拒绝启动。
- 变更启动、依赖或部署时，在干净目录使用目标 JAR 检查实际表现。先核对迁移清单和数据库版本，再切换应用。记录前后版本、配置差异及回退步骤。不要通过删除历史或强制修复校验和完成升级。
- MySQL 发布验证使用 8.4，CI 显式启用 `mysql-it`。本地其他版本的通过结果需注明版本。外部服务未实际连接时，描述为装配测试或模拟测试。

## 对象存储

中间件测试覆盖配置校验、替换实现、路径限制及签名。真实读写需要专用、可丢弃的 S3 兼容服务，按 [S3ObjectStorageIT](../backend/src/test/java/com/example/platform/infrastructure/storage/s3/S3ObjectStorageIT.java) 的回环地址和测试凭据准备，禁止指向正式桶。执行 `sh ./mvnw -Dtest=S3ObjectStorageIT test` 验证上传、下载、签名及删除。该检查与 MySQL 验证相互独立。

## 容量与恢复

先考虑业务时限、允许的错误率、数据规模和并发分布，再选[部署参数](../backend/config/application.example.yml)。示例数值只用于起步。最大同时运行副本数包含滚动发布期间的新旧实例，乘以每实例连接池上限后，加上其他应用及运维预留，不能超过数据库可用连接预算。

- 分别限制建立连接、连接池等待、数据库通信、SQL 执行及锁等待。JDBC URL 示例以毫秒为单位。池等待、业务执行、远程调用及可能的重试共同占用请求时限。HTTP 连接超时不限制整个用例时长。让应用有时间在网关超时前返回明确结果。
- 优先观察请求吞吐、P95/P99、失败类别、线程队列、GC、数据库连接等待、慢 SQL 和锁竞争。使用 Actuator/Micrometer 的 `http.server.requests`、`hikaricp.connections.*`、`jvm.*` 等已有指标。按部署平台接入受控采集，默认只开放健康探针。禁止用订单号、用户 ID 等高基数值作标签。
- 按[MySQL 集成测试](../README.md#mysql-集成测试)准备独立可丢弃的测试库。在 `backend/` 手动运行[压测程序](../backend/examples/transaction-demo/src/test/java/com/example/platform/modules/transactiondemo/OrderLoadBaseline.java)，普通 CI 不执行该程序。

```sh
sh ./mvnw "-Pexamples,mysql-it" "-Dit.test=OrderLoadBaseline" verify
```

本机回环 HTTP，真实 MySQL，单节点、连接池上限 2。先预热 20 次，再以 1、4、12、1 个客户端逐级运行，每级 120 个请求，20% 使用同一个已提交的键。每级重置为新的 SKU。`OrderLoad` 行输出请求吞吐、端到端耗时、错误率、采样连接峰值、排队峰值及平均取连接耗时，并按实际订单核对库存守恒。吞吐包含重放。短时采样可能错过峰值，不能外推生产容量。

复测固定机器、JDK、数据量、日志及数据库配置。记录何时开始排队，吞吐是否继续上升，降载后错误率、排队数和尾延迟是否恢复。发布前按真实读写比例、热点、持续时间和目标环境另测。出现数据错误立即停止，延迟或错误率超标时撤销本次调参或扩容并复测。

### 多实例和停机

[双实例测试](../backend/examples/transaction-demo/src/test/java/com/example/platform/modules/transactiondemo/OrderClusterIT.java)在同一 JVM 启动两个独立 Spring 上下文、HTTP 监听器和连接池。用数据库行锁让请求重叠，验证争抢最后一件库存、同键只扣一次、一个池耗尽时另一实例可用，以及关闭监听后在途订单完成、另一实例重放成功。

部署时先摘流，再发送 SIGTERM。容器退出宽限期应覆盖摘流、各关闭阶段及余量。[Compose](../deploy/compose.yaml)设置 45 秒，示例配置每个关闭阶段允许 20 秒。按实际后台任务和长请求调整。在真实入口验证新流量转移、在途结果可查、进程按时退出和重启后就绪。失败时暂停发布并恢复可用副本，避免直接重发结果未知的写入。
