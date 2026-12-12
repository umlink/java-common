# Java Common

Java Common 是一个基于 Java 21 和 Spring Boot 4 的模块化后端模板，适合同时提供管理端和用户端 API 的项目。两个应用可以独立部署，共享接口契约和基础设施。首次启动只需 JDK，数据库、缓存和搜索可随后按需启用。

[快速开始](#构建与启动) · [Docker 部署](#docker-部署) · [架构](#项目架构) · [配置](#按需启用基础设施) · [接口文档](#接口文档) · [验证与基线](docs/verification.md) · [开发指南](AGENTS.md)

## 项目架构

```text
platform-admin/                管理端应用，包含管理路由、鉴权和业务装配
platform-h5/                   用户端应用，当前提供 Web 入口和健康探针
platform-agent/                Agent 业务，包含领域规则、用例、Mapper 和迁移
shared/
├── platform-common/           JSON 响应、错误码等公共契约
├── platform-framework/        Spring MVC 异常处理、安全响应和请求追踪
└── platform-infrastructure/   MySQL、Redis、Elasticsearch 按需装配
```

Admin 显式导入 `AgentModule`，启用 `agent` 后由模块注册创建服务和 Mapper。Admin 负责路由与鉴权，Agent 内部独立校验名称和创建键，在同一事务内完成写入和幂等判断。H5 独立发布，当前不引入 Agent。[功能职责](docs/rule/domain.md#多入口复用) · [模块接入指南](docs/rule/modules.md#模块接入清单)

## 核心能力

- **按需启动**。同一个 JAR 通过本地 YAML 选择中间件。默认启动无需连接外部服务，启用组件后会校验其必需端点。
- **持久化与分页**。MyBatis-Plus 提供单表 CRUD，Admin 启用 Agent 时装配 MySQL 分页。业务模块可用 XML 表达自定义 SQL。[持久化开发规范](docs/rule/infrastructure.md#mybatis-plus-与分页)
- **统一接口与追踪**。业务 JSON 返回 `code`、`message`、`data`、`traceId`。原先读取 `success` 的客户端应按 HTTP 状态判断结果，再按 `code` 处理具体原因。响应头 `X-Trace-Id` 可关联服务端日志。
- **可重试的写入示例**。Agent 创建结合 MySQL 唯一约束和事务处理并发请求。同一创建者用相同键和名称重试会得到原资源 ID，换用不同名称则返回 409。
- **可执行的开发约束**。ArchUnit 检查公共模块的依赖方向，以及 Admin 和已接入业务的 Controller、Service 和领域分层。[开发约定](AGENTS.md)

## 构建与启动

准备 JDK 21，在仓库根目录用 Maven Wrapper 构建。首次构建需要下载 Maven 和依赖。构建开始时检查 JDK 至少为 21、Maven 至少为 3.9，以及 POM 中的重复依赖声明。

```sh
# macOS / Linux
sh ./mvnw clean verify
java -jar platform-admin/target/platform-admin-0.1.0-SNAPSHOT.jar
```

```powershell
# Windows PowerShell
.\mvnw.cmd clean verify
java -jar platform-admin/target/platform-admin-0.1.0-SNAPSHOT.jar
```

访问 `http://localhost:8080/actuator/health`，返回 HTTP 200 且 `status` 为 `UP` 即启动成功。要同时体验 H5，可在另一个终端为它指定端口。

```powershell
java -jar platform-h5/target/platform-h5-0.1.0-SNAPSHOT.jar --server.port=8081
```

两端默认监听 8080。`/actuator/health/liveness` 检查进程，`/actuator/health/readiness` 在 Admin 启用 Agent 时还检查数据库。三个健康端点允许匿名 GET，部署时应限制管理网络的访问范围。

<details>
<summary>Windows 启动提示：Unable to establish loopback connection</summary>

遇到此错误时，可临时将 Java 的 Unix 域套接字目录指向构建目录。

```powershell
java "-Djdk.net.unixdomain.tmpdir=$(Resolve-Path platform-admin/target)" -jar platform-admin/target/platform-admin-0.1.0-SNAPSHOT.jar
```

</details>

## Docker 部署

在仓库根目录使用支持 BuildKit 的 Docker 和 Docker Compose 插件。镜像内使用 Maven Wrapper 编译，宿主机无需安装 JDK。

| 部署方式 | 命令 | 默认宿主机端口 |
| --- | --- | --- |
| 仅 Admin | `docker compose up -d --build admin` | 8080 |
| 仅 H5 | `docker compose up -d --build h5` | 8081 |
| 两端一起 | `docker compose up -d --build` | Admin 8080、H5 8081 |

两端各运行一个容器，共用[构建文件](Dockerfile)。Agent 随 Admin 发布，启用 `agent` profile 后开放业务接口；`shared/` 中的模块作为依赖打包。只需构建某端镜像时，例如 H5，可执行 `docker build --build-arg APP_MODULE=platform-h5 -t java-common-h5 .`。

默认空配置即可启动。需要中间件时，将[配置示例](config/application.example.yml)复制到宿主机的 `config/admin/application.yml` 或 `config/h5/application.yml`，按需创建目录。[Compose](compose.yaml) 将对应目录只读挂载到各自的 `/app/config`。配置应允许容器用户（UID 10001）读取。连接地址填写容器可达的主机名；容器内的 `localhost` 指容器自身。

用 `ADMIN_PORT`、`H5_PORT` 调整宿主机端口。按本节部署时，应用应在容器内监听 8080，供端口映射和就绪探针使用。`docker compose ps` 可查看健康状态，`docker compose down` 移除本次部署。镜像构建跳过测试，发布前按下文运行 `clean verify`。

## 按需启用基础设施

将[本地 YAML 示例](config/application.example.yml)复制为各端运行目录下的 `config/application.yml`，填写对应段，在 `spring.profiles.active` 加入所需项并重启。两端配置不同时，从各自目录用 JAR 绝对路径启动；容器挂载到相同相对位置。默认列表为空，启用的组件缺少必需端点时启动失败。

| Profile | 启用行为及配置 |
| --- | --- |
| `mysql` | 数据源使用 `spring.datasource.*`。单独启用提供数据库基础设施，Agent Mapper、分页及业务迁移仍由 `agent` 装配。 |
| `agent` | 仅 Admin。启用 Agent API、MySQL、业务迁移和分页，须配置数据源与 `agent.security.*`。 |
| `redis` | 用 `spring.data.redis.*` 配置 URL、单机、集群或哨兵，例如 `active: [redis]`。 |
| `elasticsearch` | 用 `spring.elasticsearch.uris` 配置客户端，按集群配置认证及 TLS。 |

## 接口文档

Admin 和 H5 默认关闭 OpenAPI 与 Swagger UI。在所需应用的本地 `config/application.yml` 中将 `docs` 加入 `spring.profiles.active`，重启后在该应用端口访问：

- Swagger UI 使用 `/swagger-ui.html`。
- OpenAPI JSON 使用 `/v3/api-docs`，YAML 使用 `/v3/api-docs.yaml`。

仅启用 `docs` 无需中间件。当前 H5 暂无业务接口。Admin 使用 `active: [docs, agent]` 并完成下节的 Agent 配置后，文档才包含创建接口。只需机器可读文档时，可设置 `springdoc.swagger-ui.enabled: false`。

文档端点启用后可匿名读取。仅在本机或受控环境启用；使用 UI 调试业务接口仍需该接口要求的令牌与权限。[OpenAPI 开发约定](docs/rule/http-api.md#openapi)

## 启用 Agent 业务

创建专用 MySQL 8.4 LTS 数据库（InnoDB），账号须能执行 Flyway 迁移和业务读写。启用 `agent` profile，可在本地 YAML 配置，也可用 `--spring.profiles.active=agent` 启动 Admin。连接和鉴权参数可通过以下环境变量提供；使用变量时省略本地 YAML 对应键，避免空值覆盖。

已有部署若覆盖了旧键 `mybatis.mapper-locations`，请迁移到 `mybatis-plus.mapper-locations` 并更新 XML 路径。Agent 默认路径为 `classpath*:mybatis/agent/*.xml`。

| 环境变量 | 用途 |
| --- | --- |
| `AGENT_DB_URL`、`AGENT_DB_USERNAME`、`AGENT_DB_PASSWORD` | JDBC 地址及凭据，如 `jdbc:mysql://localhost:3306/agent_platform` |
| `AGENT_JWT_ISSUER`、`AGENT_JWT_AUDIENCE` | 受信签发方、资源受众 |
| `AGENT_JWT_JWK_SET_URI` | 发行方受信的 HTTPS JWKS 地址，启动时校验，资源服务仅验签 RS256 访问令牌。[地址限制与本地测试](docs/rule/security.md#jwks-地址) |

### 接口前缀

[公共根](shared/platform-framework/src/main/resources/platform-web.yml) `platform.api.prefix` 默认 `/api`，[模块段](platform-admin/src/main/resources/application-agent.yml) `platform.api.modules.agent` 默认 `agent`。若两项分别配置为 `/backend` 和 `assistants`，创建路径为 `/backend/assistants/admin/agents`。网关按访问端转发完整路径，运维端点独立。

### 创建 Agent

`POST /api/agent/admin/agents`，JSON 请求示例 `{"name":"知识助手"}`。提交 `Authorization: Bearer <access-token>`（scope 为 `agent.write`）和 `Idempotency-Key`。若指定 Accept，应允许 JSON。

名称去除首尾空白后为 1–120 个 Unicode 码点，排除控制字符。幂等键为 1–100 个 ASCII 字母、数字或 `._:-`，区分大小写。以 issuer、subject 和创建键去重，保留初始名称至记录生命周期结束。

| HTTP | 结果 |
| --- | --- |
| 201 | `OK`；同一创建者同键同参重放得到相同的 `data.id` |
| 400 | `VALIDATION_FAILED`，名称、请求体或键无效 |
| 401 / 403 | `UNAUTHENTICATED` / `FORBIDDEN`，身份无效或权限不足。401 带 `WWW-Authenticate` |
| 405 | `METHOD_NOT_ALLOWED`，有权限但方法不符，返回 `Allow: POST` |
| 406 | Accept 不兼容，空正文、带 `X-Trace-Id`，无写入 |
| 409 | `IDEMPOTENCY_KEY_REUSED`，同键不同名称 |
| 415 | `UNSUPPORTED_MEDIA_TYPE`，请求的 `Content-Type` 不受支持，无写入 |
| 500 | `INTERNAL_ERROR`，服务内部错误。重试同一创建请求时复用原幂等键和名称 |

响应字段、错误码及媒体协商见 [HTTP 契约](docs/rule/http-api.md)。

## MySQL 集成测试

默认构建覆盖领域和响应契约、模块边界、基础设施按需装配、BaseMapper 语句生成与参数绑定、JWT 验签与公钥轮换、请求追踪与异常日志脱敏，以及 H5 的健康状态和管理路由隔离。

数据库集成测试使用专用 MySQL 8.4 库（库名以 `_test` 结尾）。设置 `AGENT_TEST_DB_URL`、`AGENT_TEST_DB_USERNAME`、`AGENT_TEST_DB_PASSWORD`，然后运行：

```powershell
.\mvnw.cmd -Pmysql-it clean verify
```

测试会迁移并写入样本记录，使用临时签名密钥和本机公钥服务，验证 JWT、事务、同键并发、幂等重放及分页。Admin 测试上下文忽略系统环境中的部署配置，直接读取上述三个测试变量。打包后的 Admin 子进程只接收测试指定的环境变量和临时 YAML，验证前缀、跨实例重放、数据库不可用和迁移校验失败。

合并和发布设置 `CI=true`，提供同一组测试变量，运行根目录 `sh ./mvnw clean verify` 自动启用集成测试并校验引擎版本。容器验证、覆盖率报告与性能测量见[验证与基线](docs/verification.md)。
