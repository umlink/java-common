# Java Common

Java Common 是一个基于 Java 21 和 Spring Boot 4 的模块化单体后端模板。项目用一个 Maven 模块构建一个可执行 JAR，管理端和将来的用户端接口按包区分。默认启动只需 JDK，数据库、缓存和搜索按需启用。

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

创建 Agent 的管理路由和令牌校验归 `admin`，写入和幂等判断归 `agent`。两者在同一进程运行。当前没有用户端业务接口；添加第一条时再建 `h5` 包，不另开应用。[模块接入指南](docs/rule/modules.md#模块接入清单)

## 核心能力

- **按需启动**。同一个 JAR 通过本地 YAML 选择中间件。默认启动无需连接外部服务，启用组件后会校验其必需端点。
- **持久化与分页**。MyBatis-Plus 提供单表 CRUD，启用 Agent 业务时装配 MySQL 分页。业务模块可用 XML 表达自定义 SQL。[持久化开发规范](docs/rule/infrastructure.md#mybatis-plus-与分页)
- **统一接口与追踪**。业务 JSON 返回 `code`、`message`、`data`、`traceId`。原先读取 `success` 的客户端应按 HTTP 状态判断结果，再按 `code` 处理具体原因。响应头 `X-Trace-Id` 可关联服务端日志。
- **可重试的写入示例**。Agent 创建结合 MySQL 唯一约束和事务处理并发请求。同一创建者用相同键和名称重试会得到原资源 ID，换用不同名称则返回 409。
- **可执行的开发约束**。ArchUnit 检查公共包的依赖方向和 Controller、Service、领域分层。[开发约定](AGENTS.md)

## 构建与启动

准备 JDK 21，在仓库根目录用 Maven Wrapper 构建。首次构建需要下载 Maven 和依赖。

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

访问 `http://localhost:8080/actuator/health`，返回 HTTP 200 且 `status` 为 `UP` 即启动成功。应用默认监听 8080。`/actuator/health/liveness` 检查进程，`/actuator/health/readiness` 在启用 Agent 时还检查数据库。三个健康端点允许匿名 GET，部署时应限制管理网络的访问范围。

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

[Compose](compose.yaml) 启动一个应用容器，默认宿主机端口为 8080，可通过 `APP_PORT` 覆盖。容器内保留 8080，供端口映射和就绪探针使用。只构建镜像可运行 `docker build -t java-common .`。

默认无需外部配置。需要中间件时，将[配置示例](config/application.example.yml)复制到 `config/application.yml` 并填写端点。Compose 将 `config/` 只读挂载到 `/app/config`；配置需允许容器用户（UID 10001）读取。连接地址填写容器可达的主机名；容器内的 `localhost` 指容器自身。

`docker compose ps` 查看健康状态，`docker compose down` 停止本次部署。镜像构建不替代测试；发布前按下文运行 `clean verify`。

### 从旧版多模块和双应用迁移

| 旧版 | 单体分支 |
| --- | --- |
| 根 POM 聚合 `platform-admin`、`platform-h5`、`platform-agent` 和 `shared/` 下的 Maven 模块 | 根目录一个 `pom.xml`，源码归入 `src/`，通过 Java 包划分职责 |
| Admin、H5 分别打包和部署 | 只构建和部署 `target/java-common-0.1.0-SNAPSHOT.jar`；不再分别启动 Admin、H5 |
| `config/admin/application.yml` 和 `config/h5/application.yml` | 以 Admin 配置为基准，将仍需使用的 H5 设置按需合入 `config/application.yml`；同名配置核对后保留一个值 |
| 两个 Compose 服务，分别用 `ADMIN_PORT` 和 `H5_PORT` | 一个 `app` 服务，用 `APP_PORT` 设置主机端口；网关将原有 API 路径原样转发到同一个应用端口 |

原有 Agent 路由、鉴权和 Flyway 迁移保持不变。使用旧库时保留现有迁移历史，不重建库。

已有 Compose 环境先用不同的项目名（`docker compose -p`）和空闲的 `APP_PORT` 启动新应用，避免旧容器占用 8080。确认健康、启用 Agent 时的数据库就绪和网关路由后再切流量。保留原配置和镜像用于回退；退役时用原项目名和旧 Compose 配置停旧容器，不删除数据库或卷。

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

已有部署若覆盖了旧键 `mybatis.mapper-locations`，请迁移到 `mybatis-plus.mapper-locations` 并更新 XML 路径。Agent 默认路径为 `classpath*:mybatis/agent/*.xml`。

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
