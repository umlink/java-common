# Java Common

基于 Java 21 和 Spring Boot 4 的模块化单体，提供 Agent 管理、H5 账号和多实例流式对话。后端 JAR 和 H5 静态资源分别构建、发布和回滚。

[快速开始](#构建与启动) · [配置](#按需启用基础设施) · [Docker](#docker-部署) · [对话](#文本对话-api) · [H5](#h5-用户端) · [接口文档](#接口文档) · [测试](#mysql-集成测试) · [开发约定](AGENTS.md)

## 构建与启动

安装 JDK 21。后端命令均在 `backend/` 下执行。Windows PowerShell 将 `sh ./mvnw` 换成 `.\mvnw.cmd`。

```sh
sh ./mvnw clean verify
java -jar target/java-common-0.1.0-SNAPSHOT.jar
```

默认端口 8080，无需外部服务。访问 [健康检查](http://localhost:8080/actuator/health)，返回 HTTP 200 和 `UP` 即可。设置了 `CI=true` 的环境还需准备 [MySQL 测试库](#mysql-集成测试)。

<details>
<summary>Windows 启动报 Unable to establish loopback connection</summary>

可将 Java 的 Unix 域套接字目录临时指向可写的本地路径。测试时在当前终端为 Maven 和测试 JVM 设置同一个参数，例如 `$env:JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=$($PWD.Path)"`。

```powershell
java "-Djdk.net.unixdomain.tmpdir=$(Resolve-Path target)" -jar target/java-common-0.1.0-SNAPSHOT.jar
```

</details>

## 项目架构

```mermaid
flowchart LR
    admin["管理端 JWT"] -->|agent.write| agent["Agent 创建与幂等"]
    admin -->|user.write| user["用户开通"]
    admin -->|chat.model.write| models["模型登记"]
    h5["H5 /chat/"] --> gateway["同源网关"]
    gateway --> auth["登录与会话恢复"]
    gateway --> chat["对话 API"]
    client["外部客户端"] --> chat
    chat --> run["生成与可选摘要"]
    run --> upstream["模型服务"]
    chat --> stream["SSE 订阅与恢复"]
    agent & user & models & auth & chat & run & stream --> db[("MySQL")]
    auth & chat & run & stream --> redis[("Redis")]
    chat & run --> files[("可选私有对象存储")]
```

[Java 源码](backend/src/main/java/com/example/platform/)按访问端和业务能力分包，详见[模块职责与接入](docs/rule/modules.md)。[应用资源](backend/src/main/resources/)包含配置、Flyway 迁移和 Mapper XML。[H5 工程](frontend/h5/README.md)独立构建。[文字对话主链路图](docs/chat-architecture.svg)展示跨实例生成、推流和快照恢复。

## 按需启用基础设施

将[配置示例](backend/config/application.example.yml)复制到运行目录的 `config/application.yml`，填写对应段，将所需项加入 `spring.profiles.active` 并重启。启用组件时校验必需端点。

| Profile | 用途与依赖 |
| --- | --- |
| `mysql` | `spring.datasource.*`。单独启用只提供数据源，业务迁移随业务模块装配。 |
| `redis` | `spring.data.redis.*` 支持 URL、单机、集群或哨兵。 |
| `elasticsearch` | `spring.elasticsearch.uris`，按集群配置认证及 TLS。 |
| `agent` | Agent 管理、Mapper 和 MyBatis-Plus 分页，自动启用 MySQL。 |
| `chat` | 用户端对话，自动启用 MySQL 和 Redis。 |
| `h5-auth` | 管理员建号和内置登录，自动启用 MySQL 和 Redis。 |
| `docs` | 开放已启用接口的 OpenAPI 和 Swagger UI，单独启用无需中间件。 |

各业务共用 Flyway 历史，增开模块允许补跑低版本。关闭模块保留表与迁移记录。默认按已启用模块校验，完整校验同时启用 `agent,chat,h5-auth`。详见[配置与迁移](docs/rule/infrastructure.md#配置与迁移)。

`/actuator/health/liveness` 检查进程。启用 Agent 或 Chat 后，`/actuator/health/readiness` 检查应用和 MySQL。仅启用内置登录业务时还检查 Redis。健康端点允许匿名 GET，部署时限制访问范围。

## Docker 部署

使用 BuildKit 和 Compose，在 `deploy/` 下执行 `docker compose up -d --build`。通过 `docker compose ps` 检查状态。单独发布时指定 `app` 或 `h5` 并加 `--no-deps`。分别保留上一个版本的镜像和相匹配的配置，回滚时只替换对应服务。数据库迁移须兼容回滚版本。

[后端镜像](backend/Dockerfile)使用 JDK 21 构建。[Compose](deploy/compose.yaml) 将 `backend/config/` 只读挂载到 `/app/config`，UID 10001 需能读取。中间件须从容器可达。宿主机变量需显式传入，附件服务见 [RustFS 部署](docs/chat-storage.md)。Compose 默认项目名为 java-common。已有部署如使用其他项目名，升级时保留原项目名和环境文件，避免误用新卷。默认仅在宿主机回环地址开放 API 8080 和 H5 8081，可用 `APP_PORT`、`H5_PORT` 调整。

[H5 镜像](frontend/h5/Dockerfile)使用仓库根目录作为构建上下文，只复制前端和 [Nginx 配置](deploy/nginx/h5.conf.template)。同源转发 H5 API，不公开管理端、健康检查和接口文档。部署入口要求 HTTPS。代理覆盖客户端提供的来源地址，后端仅应信任受控代理。已有外层网关时，须在入口校验来源并按实际网络配置可信代理，验证不同客户端不会共享登录限流。SSE 沿途关闭响应缓冲和缓存。

前置 HTTPS 网关时，在部署环境为 `H5_TRUSTED_PROXY` 填写 H5 容器看到的直接代理 IP，并让该代理覆盖来源头。未配置时不信任转发地址。详见[来源地址与版本切换](frontend/h5/README.md#来源地址与版本切换)。当前服务器入口、备份及维护方式见[服务器部署与维护](docs/server-deployment.md)。

## 接口文档

在本地或受控环境启用 `docs`，访问 `/swagger-ui.html`、`/v3/api-docs` 或 `/v3/api-docs.yaml`。例如 `active: [docs, agent]` 加载 Agent 接口。只需 OpenAPI 时设置 `springdoc.swagger-ui.enabled: false`。

文档默认关闭，开启后允许匿名读取。调用业务接口仍需相应权限。业务 JSON 使用 `code`、`message`、`data`、`traceId`。先判断 HTTP 状态，再处理错误码，通过 `X-Trace-Id` 关联日志。详见 [HTTP 契约](docs/rule/http-api.md)。

## 启用 Agent 业务

准备专用 MySQL 8.4 LTS 数据库（InnoDB），账号须能执行迁移和业务读写。启用 `agent`，填写数据源和 `agent.security.*`。也可省略外部 YAML 对应键，使用以下环境变量。

| 环境变量 | 内容 |
| --- | --- |
| `AGENT_DB_URL`、`AGENT_DB_USERNAME`、`AGENT_DB_PASSWORD` | JDBC 地址及凭据，如 `jdbc:mysql://localhost:3306/agent_platform` |
| `AGENT_JWT_ISSUER`、`AGENT_JWT_AUDIENCE`、`AGENT_JWT_JWK_SET_URI` | 管理端签发方、受众和受信 HTTPS JWKS 地址，验签算法 RS256。HTTP 仅允许本机测试使用 `localhost` 或 `127.0.0.1` |

### 创建 Agent

`POST /api/agent/admin/agents` 使用 JSON `{"name":"知识助手"}`。请求头包括 `Authorization: Bearer <access-token>`（`agent.write`）及 `Idempotency-Key`。指定 `Accept` 时需允许 JSON。

名称去除首尾空白后为 1～120 个 Unicode 码点，不含控制字符。键为 1～100 个 ASCII 字母、数字或 `._:-`。按签发方、主体和键去重，在记录生命周期内用初始名称判定重放。

- 创建及同键同参重放均返回 201 和相同的 `data.id`。同键异参返回 `409 IDEMPOTENCY_KEY_REUSED`。
- 参数错误返回 400，身份或权限问题返回 401/403，方法不符返回 405 并带 `Allow: POST`。不兼容的 `Accept` 返回空正文 406，不支持的请求媒体类型返回 415，均无写入。

[公共根](backend/src/main/resources/platform-web.yml) `platform.api.prefix` 和[模块段](backend/src/main/resources/application-agent.yml) `platform.api.modules.agent` 可配置。网关转发完整路径，运维端点独立。

## 文本对话 API

1. 启用 `chat`，配置 MySQL 和 Redis。共用聊天表的实例使用相同的 Redis 与 `CHAT_REDIS_NAMESPACE`。命名、用途和过期策略见 [Redis Key 规范与清单](docs/rule/infrastructure.md#redis-key-规范与清单)。
2. 设置用户 JWT 的 `CHAT_JWT_ISSUER`、`CHAT_JWT_AUDIENCE`。外部认证填写 `CHAT_JWT_JWK_SET_URI`，内置登录同时启用 `h5-auth`。
3. 设置完整的 HTTPS 流式 Chat Completions 地址、模型名和凭证（`CHAT_MODEL_URL`、`CHAT_MODEL`、`CHAT_MODEL_API_KEY`）。使用[示例配置](backend/config/application.example.yml)时填写 `chat.model-url` 和 `chat.model` 或移除空值键。本机测试可对 `127.0.0.1`、`localhost` 使用 HTTP。
4. 默认要求硬额度（`chat.require-hard-quota=true`）。确认主库、[Redis 禁止淘汰及计数完整性](docs/chat-v1.3.md#准入与额度释放)和供应商或网关硬额度后，将 Redis 键 `<namespace>:chat:v13:admission` 设为 `OPEN`。设为 `PAUSED` 后不再受理新生成，已排队的任务也无法通过调用前的检查。已发出的上游请求可能继续计费。

客户端通过 [`/api/chat/h5`](docs/chat-v1.3.md#对话-http-接口) 首发、查询历史和任务、订阅 SSE。支持跨实例续读，无需粘性会话。Redis 故障时仍可从主库查询和取消。网关须限制请求体和写超时，并关闭 SSE 缓冲。

| 能力 | 说明 |
| --- | --- |
| [上下文预算](docs/chat-v1.3.md#上下文预算) · [增量摘要](docs/chat-context-compaction-plan.md) | 自动管理历史。手动与自动压缩默认关闭，摘要调用可能另行计费。 |
| [模型和附件](docs/chat-enhancements-implementation.md) · [私有存储](docs/chat-storage.md) | 按轮选择模型、思考档位，按能力启用图片、文本文件及文档解析。 |
| [单张文生图](docs/chat-image-generation-plan.md) | 使用独立图片输出目标，默认关闭。 |

## H5 用户端

按[登录说明](docs/h5-user-auth.md#启用)启用 `chat,h5-auth` 并由管理员开通账号。H5 使用 Node.js 22.18+（22.x）或 24+。在 `frontend/h5/` 执行 `npm ci` 和 `npm run build`，将 `dist/` 部署在 `/chat/`。Java 仅提供 API。

[页面入口](deploy/nginx/15-h5-routes.sh)在容器启动时写入同源接口路径。使用自定义路径时确保 H5 与后端的公共前缀和模块段一致。详见 [H5 开发与部署](frontend/h5/README.md)、[交互设计](frontend/h5/design.md)和[消息展示与验收](docs/chat-message-rendering-plan.md)。

## MySQL 集成测试

使用独立 MySQL 8.4 测试库，库名以 `_test` 结尾。设置 `AGENT_TEST_DB_URL`、`AGENT_TEST_DB_USERNAME`、`AGENT_TEST_DB_PASSWORD`，运行 `sh ./mvnw -Pmysql-it clean verify`。合并和发布时设置 `CI=true` 并提供上述变量，后端目录 `clean verify` 会自动启用 `mysql-it`。

`mysql-it` 当前运行 [AgentCreationIT](backend/src/test/java/com/example/platform/admin/AgentCreationIT.java)，校验数据库版本，执行迁移并写入样本，验证 Agent 认证、事务、并发幂等、分页和打包后重放。聊天和登录的真实读写需另跑[双实例联调](#双实例联调)。

### 双实例联调

在 `backend/` 使用本机隔离的 MySQL 和 Redis，设置[测试库变量](#mysql-集成测试)和 `CHAT_TEST_REDIS_PORT`。JDBC URL 须形如 `jdbc:mysql://127.0.0.1:3306/java_common_test`。准备 Python 3 和 OpenSSL。禁止使用生产资源。

用本次构建的 JAR 运行[聊天脚本](backend/src/test/scripts/chat_v13_smoke.py)。尚未构建时，执行[后端构建](#构建与启动)。涉及内置登录或页面时另需 [H5 构建](frontend/h5/README.md#检查与构建)、sh 和 Nginx。

```sh
python3 src/test/scripts/chat_v13_smoke.py target/java-common-0.1.0-SNAPSHOT.jar
```

默认以临时 JWKS 和可控模型验证跨实例受理、推流、恢复、取消及 Redis 故障降级。每次运行使用独立 Redis 命名空间。共用测试库时串行运行，避免回收器向错误的命名空间写入通知和释放名额。并行运行需独立数据库。

- [内置登录与聊天](docs/h5-user-auth.md#验证)在 Python 命令前加 `CHAT_TEST_LOCAL_AUTH=1`。涉及附件或生图时按[增强联调](docs/chat-enhancements-implementation.md#6-启用与联调)准备 RustFS 并同时设置 `CHAT_TEST_INPUTS=1`。
- 在 Python 命令前加 `CHAT_TEST_WORKER_EXIT=1` 验证拒绝、排队超时、取消和进程退出，或加 `CHAT_TEST_COMPACTION=1` 验证三实例压缩。脚本只终止本次启动的工作进程。
- 在 Python 命令前加 `CHAT_TEST_CAPACITY=1`，用模拟模型分档验证 10、30、50、100、128 个账号各生成一次、每个任务建立 4 条 SSE。脚本只为测试进程提高并发配置。校验跨实例原键重放、正文归属、终态、模型请求数、实例满载与跨实例账号限流的区别，以及断流后的订阅名额释放。需要足够的本机文件描述符和 Redis 连接数，此项不衡量真实模型吞吐量。
- [SSE 分档回放](backend/src/test/scripts/chat_sse_load.py)在上述 Python 命令前加 `CHAT_TEST_SSE_LOAD=mysql-test CHAT_REQUESTSPERMINUTE=500 CHAT_PEROWNERSTREAMS=32`。将 `mysql-test` 换成本机隔离的 MySQL 容器名。容器需启用 `performance_schema`，提供 MySQL 客户端和 `MYSQL_ROOT_PASSWORD`。发送字节统计覆盖整个实例。
- 完成[两端构建和浏览器准备](docs/chat-enhancements-implementation.md#6-启用与联调)后，运行 `sh src/test/scripts/verify_chat.sh target/java-common-0.1.0-SNAPSHOT.jar`，按 [CI](.github/workflows/verify.yml) 顺序覆盖双实例、工作节点退出、压缩、登录与 RustFS。可加 `CHAT_TEST_SCROLL=1`、`CHAT_TEST_RENDER=1` 采样滚动及长回复性能。
- 后端镜像另用 `docker build -t java-common:it .` 和 `sh src/test/scripts/module_profiles_smoke.sh java-common:it` 验证模块组合及旧库升级。CI 只验证，发布前另核对[故障与容量验收](docs/chat-v1.3.md#发布条件)。
