# Java Common

Java Common 是基于 Java 21 和 Spring Boot 4 的模块化单体，提供 Agent 管理、H5 账号和流式对话。默认构建后端 JAR，也可将 H5 页面打入同一 JAR。MySQL、Redis 和 Elasticsearch 按需启用。

[快速开始](#构建与启动) · [Docker 部署](#docker-部署) · [业务架构](#业务功能架构) · [聊天功能全貌](#聊天功能全貌) · [目录结构](#目录结构) · [配置](#按需启用基础设施) · [文本对话 API](#文本对话-api) · [H5 用户端](#h5-用户端) · [接口文档](#接口文档) · [开发指南](AGENTS.md)

## 项目架构

### 业务功能架构

```mermaid
flowchart TB
    admin["管理员 · 管理端 JWT"]
    h5["H5 用户端 /chat/"]
    client["外部对话客户端 · 用户 JWT"]

    subgraph app["Spring Boot 应用"]
        agent["Agent 管理 · 幂等创建"]
        users["账号管理 · 开通 H5 用户"]
        auth["内置认证 · 登录、恢复会话、退出"]
        chat["对话 API · 会话管理、消息与任务、上下文用量"]
        worker["生成任务 · 组装上下文、调用模型、保存快照与终态"]
        compact["可选摘要 · 规划历史区间、压缩、发布"]
        stream["SSE 订阅 · 增量续读、终态通知"]
    end

    admin -->|agent.write| agent
    admin -->|user.write| users
    h5 --> auth
    auth -->|签发访问令牌| h5
    h5 --> chat
    client --> chat
    chat -->|受理后调度| worker
    chat -->|手动确认| compact
    worker -.->|可选自动触发| compact
    h5 --> stream
    client --> stream

    db[("MySQL · Agent、账号、会话、消息、任务")]
    redis[("Redis · 登录会话、限流、生成配额、短期事件流")]
    model["模型服务 · 流式 Chat Completions"]
    agent --> db
    users --> db
    auth --> db
    auth --> redis
    chat -->|读写会话与任务、查询快照| db
    chat -->|检查接纳与额度| redis
    worker --> db
    worker -->|写入增量与终态事件| redis
    worker --> model
    compact --> db
    compact -->|检查接纳与额度| redis
    compact --> model
    stream -->|回放事件| redis
    stream -->|核对归属与终态| db
```

H5 和外部客户端均可通过 HTTP 快照恢复正文。使用内置登录时由应用签发用户令牌，使用外部身份服务时由 Chat 按配置的 JWKS 验签。[文本对话 API](#文本对话-api)

### 聊天功能全貌

[![聊天功能全貌：从 H5 发送、任务受理和模型生成，到 SSE 增量显示、HTTP 快照恢复与手动重试](docs/chat-architecture.svg)](docs/chat-architecture.svg)

### 目录结构

```text
java-common/
├── pom.xml                             Maven 构建与 H5 整包配置
├── Dockerfile                          默认后端镜像
├── compose.yaml                        容器启动、端口和配置挂载
├── config/application.example.yml      本地配置示例
├── src/main/
│   ├── java/com/example/platform/
│   │   ├── PlatformApplication.java    Spring Boot 启动入口
│   │   ├── admin/                      管理端路由、鉴权和 HTTP DTO
│   │   ├── agent/                      Agent 创建与幂等
│   │   ├── user/                       H5 账号、登录会话与令牌签发
│   │   ├── h5/                         用户端页面入口、认证接口、对话 HTTP 与 SSE
│   │   ├── chat/                       会话与任务、上下文、模型调用与增量投递
│   │   ├── common/                     JSON 响应与错误码
│   │   ├── framework/                  Web 异常处理、安全响应与追踪
│   │   └── infrastructure/             基础设施按需装配
│   └── resources/                      应用及各 profile 配置
│       ├── db/migration/               Agent、Chat 和用户模块的 Flyway 脚本
│       └── mybatis/                    Agent 和 Chat 的 Mapper XML
├── src/test/
│   ├── java/                           Java 回归与 MySQL 集成测试
│   └── scripts/                        模块迁移、双实例与浏览器冒烟
├── web/h5/
│   ├── src/                            登录与聊天页面、API 客户端、状态与流式恢复
│   ├── tests/                          对话状态、续读与会话分组回归
│   └── scripts/package.mjs             构建前端并打入 Spring Boot JAR
└── docs/                               对话契约、认证与验收文档
    ├── chat-architecture.svg           聊天功能全貌图
    └── rule/                           专题开发规范
```

Agent 管理接口的路由和鉴权归 `admin`，写入和幂等判断归 `agent`。[模块接入指南](docs/rule/modules.md#模块接入清单)

## 核心能力

- **按需启动**。同一个 JAR 通过本地 YAML 选择中间件。默认启动无需连接外部服务，启用组件后会校验其必需端点。
- **持久化与分页**。MyBatis-Plus 提供单表 CRUD，启用 Agent 业务时装配 MySQL 分页。业务模块可用 XML 表达自定义 SQL。[持久化开发规范](docs/rule/infrastructure.md#mybatis-plus-与分页)
- **统一接口与追踪**。业务 JSON 返回 `code`、`message`、`data`、`traceId`。客户端按 HTTP 状态判断结果，再按 `code` 处理具体原因。响应头 `X-Trace-Id` 可关联服务端日志。
- **可重试的写入示例**。Agent 创建结合 MySQL 唯一约束和事务处理并发请求。同一创建者用相同键和名称重试会得到原资源 ID，换用不同名称则返回 409。
- **可执行的开发约束**。ArchUnit 检查公共包的依赖方向和 Controller、Service、领域分层。[开发约定](AGENTS.md)

## 构建与启动

安装 JDK 21，在仓库根目录构建并启动：

```sh
# macOS / Linux
sh ./mvnw clean verify
java -jar target/java-common-0.1.0-SNAPSHOT.jar
```

```powershell
# Windows PowerShell
.\mvnw.cmd clean verify
java -jar target/java-common-0.1.0-SNAPSHOT.jar
```

默认端口为 8080。访问 `http://localhost:8080/actuator/health`，返回 HTTP 200 和 `UP` 即启动成功。`/actuator/health/liveness` 检查进程。启用 Agent 或 Chat 后，`/actuator/health/readiness` 检查应用和 MySQL。Redis 故障时，Chat 保留读取主库和取消任务的能力，新生成按接纳策略拒绝。只启用内置登录业务时，就绪检查同时依赖 MySQL 和 Redis。健康端点允许匿名 GET，部署时限制访问范围。

<details>
<summary>Windows 启动提示：Unable to establish loopback connection</summary>

遇到此错误时，可临时将 Java 的 Unix 域套接字目录指向构建目录。

```powershell
java "-Djdk.net.unixdomain.tmpdir=$(Resolve-Path target)" -jar target/java-common-0.1.0-SNAPSHOT.jar
```

</details>

## Docker 部署

在仓库根目录执行以下命令可构建并启动默认后端镜像。镜像内使用 Maven Wrapper 编译，宿主机需要支持 BuildKit 的 Docker 和 Docker Compose 插件。需要浏览器聊天页面时，按 [H5 整包运行说明](#h5-用户端)构建。

```sh
docker compose up -d --build
```

[Compose](compose.yaml) 启动 `app` 容器。`APP_PORT` 设置宿主机端口（默认 8080），容器内端口固定为 8080。只构建镜像可运行 `docker build -t java-common .`。

Compose 将 `config/` 只读挂载到 `/app/config`。配置须允许容器用户（UID 10001）读取；中间件地址填写容器能访问的主机名。

`docker compose ps` 查看健康状态，`docker compose down` 停止本次部署。镜像构建不替代测试；发布前按下文运行 `clean verify`。

聊天附件可选用 [RustFS 私有存储](docs/chat-storage.md)，通过 [Compose 扩展](compose.rustfs.yaml) 启动。默认启动命令无需对象存储或管理凭证。

## 按需启用基础设施

将[本地 YAML 示例](config/application.example.yml)复制为应用工作目录下的 `config/application.yml`，填写对应段，在 `spring.profiles.active` 加入所需项并重启。默认列表为空，启用的组件缺少必需端点时启动失败。

| Profile | 启用行为及配置 |
| --- | --- |
| `mysql` | 数据源使用 `spring.datasource.*`。单独启用提供数据库基础设施，Agent Mapper、分页及业务迁移仍由 `agent` 装配。 |
| `agent` | 启用 Agent 管理 API、MySQL、业务迁移和分页，须配置数据源与 `agent.security.*`。 |
| `chat` | 启用用户端对话 API，使用 MySQL 和 Redis。 |
| `h5-auth` | 启用管理员建号和 H5 登录，使用 MySQL 和 Redis。配置管理端 JWT、H5 令牌的签发方与受众、RSA 密钥对和 Redis 命名空间。[H5 用户与登录](docs/h5-user-auth.md#启用) |
| `redis` | 用 `spring.data.redis.*` 配置 URL、单机、集群或哨兵，例如 `active: [redis]`。 |
| `elasticsearch` | 用 `spring.elasticsearch.uris` 配置客户端，按集群配置认证及 TLS。 |

## 接口文档

默认关闭 OpenAPI 与 Swagger UI。在本地 `config/application.yml` 中将 `docs` 加入 `spring.profiles.active`，重启后在应用端口访问：

- Swagger UI 使用 `/swagger-ui.html`。
- OpenAPI JSON 使用 `/v3/api-docs`，YAML 使用 `/v3/api-docs.yaml`。

仅启用 `docs` 无需中间件。使用 `active: [docs, agent]` 并完成下节的 Agent 配置后，文档才包含创建接口。只需机器可读文档时，可设置 `springdoc.swagger-ui.enabled: false`。

文档端点启用后可匿名读取。仅在本机或受控环境启用；使用 UI 调试业务接口仍需该接口要求的令牌与权限。[OpenAPI 开发约定](docs/rule/http-api.md#openapi)

## 启用 Agent 业务

创建专用 MySQL 8.4 LTS 数据库（InnoDB），账号须能执行 Flyway 迁移和业务读写。启用 `agent` profile，可在本地 YAML 配置，也可用 `--spring.profiles.active=agent` 启动应用。连接和鉴权参数可通过以下环境变量提供；使用变量时省略本地 YAML 对应键，避免空值覆盖。

Agent 的 Mapper XML 位于 `mybatis/agent/`，对话的 Mapper XML 位于 `mybatis/chat/`。`agent`、`chat`、`h5-auth` 分别从 `db/migration/` 下的 `agent/`、`chat/`、`user/` 目录加载脚本，共用一份 Flyway 历史。增开模块时允许补跑较低版本。关闭模块后保留其表和历史。只加载部分模块时允许历史中存在未加载的版本，已加载的脚本仍校验已有校验和。全量校验使用三个业务 profile。

| 环境变量 | 用途 |
| --- | --- |
| `AGENT_DB_URL`、`AGENT_DB_USERNAME`、`AGENT_DB_PASSWORD` | JDBC 地址及凭据，如 `jdbc:mysql://localhost:3306/agent_platform` |
| `AGENT_JWT_ISSUER`、`AGENT_JWT_AUDIENCE` | 受信签发方、资源受众 |
| `AGENT_JWT_JWK_SET_URI` | 发行方受信的 HTTPS JWKS 地址，资源服务仅验签 RS256 访问令牌 |

### 接口前缀

[公共根](src/main/resources/platform-web.yml) `platform.api.prefix` 默认 `/api`，[模块段](src/main/resources/application-agent.yml) `platform.api.modules.agent` 默认 `agent`。若两项分别配置为 `/backend` 和 `assistants`，创建路径为 `/backend/assistants/admin/agents`。网关向同一应用转发完整路径，运维端点独立。

### 创建 Agent

`POST /api/agent/admin/agents`，JSON 请求示例 `{"name":"知识助手"}`。提交 `Authorization: Bearer <access-token>`（scope 为 `agent.write`）和 `Idempotency-Key`。若指定 Accept，应允许 JSON。

名称去除首尾空白后为 1–120 个 Unicode 码点，排除控制字符。幂等键为 1–100 个 ASCII 字母、数字或 `._:-`。以 issuer、subject 和创建键去重，保留初始名称至记录生命周期结束。

| HTTP | 结果 |
| --- | --- |
| 201 | `OK`；同一创建者同键同参重放得到相同的 `data.id` |
| 400 | `VALIDATION_FAILED`，名称、请求体或键无效 |
| 401 / 403 | `UNAUTHENTICATED` / `FORBIDDEN`，身份无效或权限不足 |
| 405 | `METHOD_NOT_ALLOWED`，有权限但方法不符，返回 `Allow: POST` |
| 406 | Accept 不兼容，空正文、带 `X-Trace-Id`，无写入 |
| 409 | `IDEMPOTENCY_KEY_REUSED`，同键不同名称 |
| 415 | `UNSUPPORTED_MEDIA_TYPE`，请求的 `Content-Type` 不受支持，无写入 |

响应字段、错误码及媒体协商见 [HTTP 契约](docs/rule/http-api.md)。

## MySQL 集成测试

默认构建覆盖领域和响应契约、包边界、基础设施按需装配、BaseMapper 语句生成与参数绑定、鉴权与追踪，以及无中间件时的健康状态和默认不注册 Agent 路由。

数据库集成测试使用专用 MySQL 8.4 库（库名以 `_test` 结尾）。设置 `AGENT_TEST_DB_URL`、`AGENT_TEST_DB_USERNAME`、`AGENT_TEST_DB_PASSWORD`，然后运行：

```powershell
.\mvnw.cmd -Pmysql-it clean verify
```

测试会迁移并写入样本记录，使用本地临时签名密钥和公钥服务，验证 JWT、事务、同键同参及异参并发、幂等重放，以及分页的行范围、计数、顺序和上限。打包后的应用 JAR 读取外部 YAML，验证前缀、创建及跨实例重放。合并和发布设置 `CI=true`，提供同一组测试变量，运行根目录 `clean verify` 自动启用集成测试并校验引擎版本。

## 文本对话 API

在 `config/application.yml` 启用 `chat`，填写 MySQL、Redis、用户端 JWT issuer 和 audience。外部认证填写 JWKS 地址；仓库内置登录时同时启用 `h5-auth`，见 [H5 用户与登录](docs/h5-user-auth.md)。共用一套聊天表的所有副本使用同一个 Redis 实例和 `CHAT_REDIS_NAMESPACE`。外部模型配置为完整的 Chat Completions 流式 URL（`CHAT_MODEL_URL`）、模型名（`CHAT_MODEL`）和凭证（`CHAT_MODEL_API_KEY`）。同一应用部署多个副本；无需粘性会话。

默认不允许新生成，直到在配置的 Redis 中将 `<namespace>:chat:v13:admission` 设为 `OPEN`。设置为 `PAUSED` 可停收和停止新认领前的模型调用。开放前应确认供应商或网关硬额度、主库归属和 Redis 状态。Redis 键不可确认时默认拒绝新生成；有资格的在途任务可以降级。数据库和 Redis 不要配置成生产资源来运行故障验收。

默认根路径：`/api/chat/h5`。JSON 接口沿用 `ApiResponse` 和 `traceId`。所有接口先验 Bearer 令牌，访问其他人的记录返回 404。

| 方法和路径 | 契约 |
| --- | --- |
| `POST /sessions` | 可选 `title`，返回 201。 |
| `POST /sessions/start` | H5 首发 `text` 和 `clientRequestId`。受理时原子创建会话与首轮任务并返回会话，首次 202，同键同参 200，同键异参 409。标题最多取首条消息的前 12 个显示字符，受 120 个 Unicode 码点的存储上限约束，截断时追加 `...`。 |
| `GET /sessions` | `size`、`beforeUpdatedAt`、`beforeId`，不带正文。 |
| `POST /sessions/{id}/rename` | 仅本人可改，`title` 非空且不超过 120 个 Unicode 码点，不含控制字符。返回更新后的会话，排序时间不变。 |
| `POST /sessions/{id}/delete` | 本人逻辑删除，重复调用仍成功，生成中返回 409。保留数据库记录及绑定的私有对象。删除后会话、任务、历史及新签名申请不可用，已签链接在有效期内仍可用。 |
| `GET /sessions/{id}/context` | 按 `modelId` 查询已保存文字问答的预计占用、纳入轮数和历史覆盖情况，以及上一次文字请求上游报告的输入、输出和总 Token。缺项为未知。估算不含草稿与本次附件，不调用模型。 |
| `GET /sessions/{id}/messages` | `size`、`beforeMessageSeq`，返回消息、下一页游标及同快照的 `activeRun`。 |
| `POST /sessions/{id}/compact` | 启用[上下文压缩](docs/chat-context-compaction-plan.md)后，提交 `clientRequestId`、`modelId` 与 `modelVersion`，返回 202 和原键可核对的 `jobId`、`statusUrl`。可能产生独立的模型费用。 |
| `GET /sessions/{id}/context?jobId=…` | 只核对指定任务状态、原因与压缩区间节省的估算量，不返回摘要正文。 |
| `POST /sessions/{id}/runs` | `text`、`clientRequestId`；首次 202，同键同参 200，同键异参 409。 |
| `GET /runs/{id}` | 读主库返回正文、快照序号、状态、模式、原因码和本轮 `usage`。未获用量返回 `null`，部分上报时 `promptTokens`、`completionTokens`、`totalTokens` 各自可空。 |
| `GET /runs/{id}/events` | SSE，`Last-Event-ID` 是已应用的十进制序号。活跃但已降级返回 204。 |
| `POST /runs/{id}/cancel` | 停止任务，返回实际状态。重复取消可读取同一终态。 |
| `POST /runs/{id}/regenerate` | 新 `clientRequestId`。仅最新失败、中断或取消回复可重试，保留原问题。 |
| `POST /runs/{id}/continue` | 仅最新一条有正文的 `INTERRUPTED / OUTPUT_LIMIT` 文字回复可手动续写。提交新 `clientRequestId`，沿用原问题、模型、档位和附件。首次 202，同键同参 200，键冲突或目标已过期 409。 |

续写会再次调用模型，可能产生费用。历史消息返回 `errorCode`，续写受理后只展示合并的回答。旧任务仍可单独查询。新任务的初始快照已包含原文，客户端先读快照再接收增量。上下文不足时返回 `400 CONTEXT_LIMIT`，不会自动重发。

SSE 发送 `delta` 与 `terminal`。增量有十进制 id；终态通知没有 id，收到后通过任务查询校正正文。跳号、静默、EOF 和断线不能当作完成；客户端保留连续前缀、限频查快照。取消或中断允许主库正文短于已显示内容。普通断线不会取消生成。

排队固定 30 秒。默认允许问题正文最多 64 KiB（`chat.max-input-bytes`），每次生成最多新增 256 KiB 正文（`chat.max-output-bytes`）。生产配置要限制请求体、代理写超时并关闭 SSE 缓冲。

文字对话默认由后端管理上下文。后端先保留系统提示、本轮问题、附件、续写前缀和回答空间，再从近到远放入完整问答，最多扫描 100 轮。历史原文保留在数据库中。本轮自身放不下时返回 `400 CONTEXT_LIMIT`。文字按 UTF-8 字节保守估算，文档解析后的实际长度由上游判断。

上下文窗口和回答上限均可留空。需要覆盖时按模型设置 `chat.catalog.targets.<id>` 下的以下字段，未设置的项继承 `chat` 下的同名配置。

| 可选项 | 两级均未设置时的行为 |
| --- | --- |
| `context-tokens` | 官方 `api.deepseek.com` 的 `deepseek-flash` 和 `deepseek-v4-pro` 按 [DeepSeek 模型列表](https://api-docs.deepseek.com/zh-cn/api/list-models/)内置 1,048,576。其他目标按 16,384 估算。服务启动和发送时均不联网探测能力 |
| `max-output-tokens` | 本地为回答预留窗口的 1/8。请求省略 `max_tokens` 和 `max_completion_tokens`，由模型服务决定输出上限，详见 [DeepSeek 请求参数](https://api-docs.deepseek.com/zh-cn/api/create-chat-completion/)。显式配置时同时用于预留和请求，须小于上下文窗口 |

需要为长会话保留早期决定时，可按[压缩配置与回退](docs/chat-context-compaction-plan.md#初始联调参数)开启 `chat.compaction.enabled`。自动触发另需 `chat.compaction.automatic`，两项默认关闭。摘要仅用于模型上下文，保留消息原文，不重传历史附件。会话逻辑删除后摘要和压缩记录也一并保留，业务接口停止访问。

更大的窗口可能携带更多历史并增加用量。部署时可按需收窄窗口。所有实例保持配置一致。

### 可选模型与附件

内置模型默认接收文字，可通过 `chat.model-image-budget` 和 `chat.model-text-files` 开启图片和文本附件输入。按[聊天增强实施设计与启用步骤](docs/chat-enhancements-implementation.md)配置受信目标并通过管理 API 登记后，H5 可按轮选择模型和思考档位，翻页时保留手选值。H5 校验附件格式、数量与大小，服务端统一检查上下文容量。附件依赖[私有 S3 存储](docs/chat-storage.md)。在文本文件基础上，内置模型可用 `chat.model-deepseek-files` 允许向 DeepSeek 上传 PDF、Office 和电子书原件。格式、计费及保留期限见[附件说明](docs/chat-enhancements-implementation.md#4-文件与资源)。文档处理会为回答预留时间，超时后不自动重传，详见[超时与运行指标](docs/chat-enhancements-implementation.md#文档超时与运行指标)。默认仅回复文字。[单张文生图](docs/chat-image-generation-plan.md)须另配并启用图片输出模型，生成结果复用私有存储，可预览和下载。

### 双实例联调

使用本机隔离的 MySQL 8.4（库名须以 `_test` 结尾）和 Redis，设置 `AGENT_TEST_DB_URL`、`AGENT_TEST_DB_USERNAME`、`AGENT_TEST_DB_PASSWORD`、`CHAT_TEST_REDIS_PORT`。测试客户端需要 Python 3 和 OpenSSL。

```sh
sh ./mvnw -Pmysql-it clean verify
python3 src/test/scripts/chat_v13_smoke.py target/java-common-0.1.0-SNAPSHOT.jar
```

每次脚本运行使用单独的 Redis 命名空间。多组脚本共用一个测试库时串行运行，并行运行时分别提供独立的测试库。回收器按数据库中的过期任务工作，混用命名空间会把终态通知和名额释放写到另一组 Redis 键。

测试启动两份 JAR，使用临时 JWKS 和可控假模型，覆盖幂等、跨实例推流、续读、终态查询、归属隔离、取消、手动重试和上下文。不调用真实供应商。外部 JWT 冒烟会再启动一个连不上 Redis 的节点，验证其就绪状态、快照查询、取消和新请求拒绝。V1.3 的主从切换、慢连接和容量故障演练在专用环境执行。

在上面的 Python 命令前加 `CHAT_TEST_WORKER_EXIT=1`，可验证执行器拒绝、排队超时、排队中取消和生成中进程退出。脚本只终止本次启动的工作节点。测试将每用户并发设为 1、生成时限设为 45 秒，等待 90 秒的 Redis 预留自然到期，检查旧任务不重发以及新请求能否恢复。[名额释放规则](docs/chat-v1.3.md#默认沿用现有网关和供应商限制)

使用相同测试变量和 JAR 运行 `CHAT_TEST_COMPACTION=1 python3 src/test/scripts/chat_v13_smoke.py target/java-common-0.1.0-SNAPSHOT.jar`，可同时验证手动、自动、关闭三种配置。脚本只终止本次启动的临时工作进程以模拟响应丢失。

可选的 [SSE 分档回放](docs/chat-v1.3-defensive-programming-review.md#3-sse-状态探测避免读取整段正文)要求测试 MySQL 运行在本机 Docker 中，容器提供 `MYSQL_ROOT_PASSWORD` 和 performance_schema。准备上述测试变量后运行以下命令，替换容器名。脚本读取计数差值，不重置实例指标。

```sh
CHAT_TEST_SSE_LOAD=java-common-it-mysql-1 CHAT_REQUESTSPERMINUTE=500 CHAT_PEROWNERSTREAMS=32 \
  python3 src/test/scripts/chat_v13_smoke.py target/java-common-0.1.0-SNAPSHOT.jar
```

[持续集成](.github/workflows/verify.yml)分开验证含 H5 的 JAR 和纯后端镜像。完成[含 H5 的打包及浏览器准备](docs/chat-enhancements-implementation.md#6-启用与联调)后，从仓库根目录运行 `sh src/test/scripts/verify_chat.sh target/java-common-0.1.0-SNAPSHOT.jar`，使用与 CI 相同的[串行入口](src/test/scripts/verify_chat.sh)验证双实例、工作节点退出、三实例压缩和含 RustFS 的 Chromium 交互。设置 `CHAT_TEST_SCROLL=1` 可在浏览器冒烟中附加长历史滚动采样。工作流不发布应用。

模块迁移回归使用一个临时 MySQL 8.4 容器和后端镜像，覆盖独立启用、增开低版本模块和旧库切换。运行 `docker build -t java-common:it .` 后执行 `sh src/test/scripts/module_profiles_smoke.sh java-common:it`。

## H5 用户端

安装 JDK 21 和 Node.js（22.x 至少 22.18，或 24 及以上）。按[配置示例](config/application.example.yml)准备 MySQL、Redis、模型及登录密钥，并配置[对话接纳开关](#文本对话-api)。从仓库根目录构建含页面的 JAR 并启动：

```sh
npm --prefix web/h5 ci
npm --prefix web/h5 run package:jar
java -jar target/java-common-0.1.0-SNAPSHOT.jar --spring.profiles.active=chat,h5-auth
```

浏览器通过应用的 `/chat/` 访问登录页。账号由具有 `user.write` 权限的管理员开通。部署使用同源 HTTPS；本机 HTTP 登录的回环配置见 [H5 用户与登录](docs/h5-user-auth.md#启用)。本地前端开发见 [H5 工程 README](web/h5/README.md)，交互与验收见 [V1.3 H5 实施方案](docs/chat-v1.3-h5-implementation.md)。
