# Java Common

Java Common 是基于 Java 21 和 Spring Boot 4 的模块化单体后端模板。根目录一个 `pom.xml`，产出一个可执行 JAR。MySQL、Redis 和 Elasticsearch 按需启用。

[快速开始](#构建与启动) · [Docker 部署](#docker-部署) · [架构](#项目架构) · [配置](#按需启用基础设施) · [接口文档](#接口文档) · [开发指南](AGENTS.md)

## 项目架构

```text
pom.xml
src/
├── main/
│   ├── java/com/example/platform/
│   │   ├── PlatformApplication.java    启动入口
│   │   ├── admin/                      管理端路由、鉴权和 HTTP DTO
│   │   ├── agent/                      Agent 用例、领域规则和 Mapper
│   │   ├── common/                     JSON 响应、错误码等公共契约
│   │   ├── framework/                  Spring MVC、安全响应与追踪
│   │   └── infrastructure/             MySQL、Redis、Elasticsearch 按需装配
│   └── resources/                     应用配置、Mapper XML 和迁移
└── test/java/                          按对应源码包组织测试
```

Agent 管理接口的路由和鉴权归 `admin`。`agent` 内部由领域对象维护名称和创建键规则，创建用例负责事务、写入和幂等判断。[模块内部职责划分](docs/rule/modules.md#模块化与可插拔设计) · [模块接入指南](docs/rule/modules.md#模块接入清单)

## 核心能力

- **按需启动**。同一个 JAR 通过本地 YAML 选择中间件。默认启动无需连接外部服务，启用组件后会校验其必需端点。
- **持久化与分页**。MyBatis-Plus 提供单表 CRUD，启用 Agent 业务时装配 MySQL 分页。业务模块可用 XML 表达自定义 SQL。[持久化开发规范](docs/rule/infrastructure.md#mybatis-plus-与分页)
- **统一接口与追踪**。业务 JSON 返回 `code`、`message`、`data`、`traceId`。客户端按 HTTP 状态判断结果，再按 `code` 处理具体原因。响应头 `X-Trace-Id` 可关联服务端日志。
- **可重试的写入示例**。Agent 创建结合 MySQL 唯一约束和事务处理并发请求。同一创建者用相同键和名称重试会得到原资源 ID，换用不同名称则返回 409。
- **可执行的开发约束**。ArchUnit 检查分层依赖、领域隔离以及一级包和业务内部能力之间的循环引用。[开发约定](AGENTS.md)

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

默认端口为 8080。访问 `http://localhost:8080/actuator/health`，返回 HTTP 200 和 `UP` 即启动成功。`/actuator/health/liveness` 检查进程；启用 Agent 后，`/actuator/health/readiness` 也检查数据库。健康端点允许匿名 GET，部署时限制访问范围。

<details>
<summary>Windows 启动提示：Unable to establish loopback connection</summary>

遇到此错误时，可临时将 Java 的 Unix 域套接字目录指向构建目录。

```powershell
java "-Djdk.net.unixdomain.tmpdir=$(Resolve-Path target)" -jar target/java-common-0.1.0-SNAPSHOT.jar
```

</details>

## Docker 部署

在仓库根目录使用支持 BuildKit 的 Docker 和 Docker Compose 插件。镜像内使用 Maven Wrapper 编译，宿主机无需安装 JDK。

```sh
docker compose up -d --build
```

[Compose](compose.yaml) 启动 `app` 容器。`APP_PORT` 设置宿主机端口（默认 8080），容器内端口固定为 8080。只构建镜像可运行 `docker build -t java-common .`。

Compose 将 `config/` 只读挂载到 `/app/config`。配置须允许容器用户（UID 10001）读取；中间件地址填写容器能访问的主机名。

`docker compose ps` 查看健康状态，`docker compose down` 停止本次部署。镜像构建不替代测试；发布前按下文运行 `clean verify`。

## 按需启用基础设施

将[本地 YAML 示例](config/application.example.yml)复制为应用工作目录下的 `config/application.yml`，填写对应段，在 `spring.profiles.active` 加入所需项并重启。默认列表为空，启用的组件缺少必需端点时启动失败。

| Profile | 启用行为及配置 |
| --- | --- |
| `mysql` | 数据源使用 `spring.datasource.*`。单独启用提供数据库基础设施，Agent Mapper、分页及业务迁移仍由 `agent` 装配。 |
| `agent` | 启用 Agent 管理 API、MySQL、业务迁移和分页，须配置数据源与 `agent.security.*`。 |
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

Agent 的 `mybatis-plus.mapper-locations` 默认为 `classpath*:mybatis/agent/*.xml`。

| 环境变量 | 用途 |
| --- | --- |
| `AGENT_DB_URL`、`AGENT_DB_USERNAME`、`AGENT_DB_PASSWORD` | JDBC 地址及凭据，如 `jdbc:mysql://localhost:3306/agent_platform` |
| `AGENT_JWT_ISSUER`、`AGENT_JWT_AUDIENCE` | 受信签发方、资源受众 |
| `AGENT_JWT_JWK_SET_URI` | 发行方受信的 HTTPS JWKS 地址，资源服务仅验签 RS256 访问令牌。启用时检查[地址格式](docs/rule/security.md#jwks-地址)。 |

### 接口前缀

[公共根](src/main/resources/platform-web.yml) `platform.api.prefix` 默认 `/api`，[模块段](src/main/resources/application-agent.yml) `platform.api.modules.agent` 默认 `agent`。若两项分别配置为 `/backend` 和 `assistants`，创建路径为 `/backend/assistants/admin/agents`。网关向同一应用转发完整路径，运维端点独立。

### 创建 Agent

`POST /api/agent/admin/agents`，JSON 请求示例 `{"name":"知识助手"}`。提交 `Authorization: Bearer <access-token>`（scope 为 `agent.write`）和 `Idempotency-Key`。若指定 Accept，应允许 JSON。

`name` 必须是 JSON 字符串。去除首尾空白后为 1–120 个 Unicode 码点，不能包含控制字符或未配对的代理码元。例如 `"123"` 是有效名称，传入数字 `123`、布尔值或 `"\uD800"` 会返回 400 且不写入。

幂等键为 1–100 个 ASCII 字母、数字或 `._:-`。以 issuer、subject 和创建键去重，保留初始名称至记录生命周期结束。

| HTTP | 结果 |
| --- | --- |
| 201 | `OK`；同一创建者同键同参重放得到相同的 `data.id` |
| 400 | `VALIDATION_FAILED`，名称、请求体或键无效。名称与键的格式校验在申请数据库连接前完成 |
| 401 / 403 | `UNAUTHENTICATED` / `FORBIDDEN`，身份无效或权限不足 |
| 405 | `METHOD_NOT_ALLOWED`，有权限但方法不符，返回 `Allow: POST` |
| 406 | Accept 不兼容，空正文、带 `X-Trace-Id`，无写入 |
| 409 | `IDEMPOTENCY_KEY_REUSED`，同键不同名称 |
| 415 | `UNSUPPORTED_MEDIA_TYPE`，请求的 `Content-Type` 不受支持，无写入 |
| 503 | `SERVICE_UNAVAILABLE`，验证令牌所需的公钥暂时无法获取。服务恢复后可用相同的键和名称重试 |

响应字段、错误码及媒体协商见 [HTTP 契约](docs/rule/http-api.md)。

## MySQL 集成测试

默认构建覆盖领域和响应契约、包边界、基础设施按需装配、BaseMapper 语句生成与参数绑定、鉴权与追踪，以及无中间件时的健康状态和默认不注册 Agent 路由。

数据库集成测试使用专用 MySQL 8.4 库（库名以 `_test` 结尾）。测试上下文和打包后的 JAR 使用同一组测试连接参数。请给测试账号仅授予该库的迁移和读写权限。设置 `AGENT_TEST_DB_URL`、`AGENT_TEST_DB_USERNAME`、`AGENT_TEST_DB_PASSWORD` 后运行以下命令。

```sh
sh ./mvnw -Pmysql-it clean verify
```

```powershell
.\mvnw.cmd -Pmysql-it clean verify
```

测试会迁移并写入样本记录，验证连接池占满时的输入校验、写入后回读失败时的事务回滚、独立连接的同键并发与重放，以及分页的行范围、计数、顺序和上限。打包后的应用 JAR 读取外部 YAML，验证前缀、创建、跨实例重放及 [JWT 公钥轮换、故障和恢复](docs/rule/security.md)。

合并和发布设置 `CI=true`，提供同一组测试变量，运行根目录 `clean verify` 自动启用集成测试并校验引擎版本。[单体分支验证](.github/workflows/verify-monolith.yml)在推送到 `refactor/monolith` 或向该分支发起合并请求时使用 Java 21 和 MySQL 8.4 运行完整构建。
