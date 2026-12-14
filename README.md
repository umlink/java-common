# Java Common

Java Common 是一个基于 Java 21 和 Spring Boot 4 的模块化后端模板，适合同时提供管理端和用户端 API 的项目。两个应用可以独立部署，共享接口契约和基础设施。首次启动只需 JDK，数据库、缓存、搜索和对象存储可随后按需启用。

[快速开始](#构建与启动) · [商品 CRUD](#商品-crud-示例) · [Docker 部署](#docker-部署) · [架构](#项目架构) · [配置](#按需启用基础设施) · [接口文档](#接口文档) · [验证与基线](docs/verification.md) · [开发指南](AGENTS.md)

## 项目架构

~~~text
backend/                       Java 21 / Maven 多模块工程
├── applications/              可独立部署的启动应用
│   ├── platform-admin/        管理端 API，按业务组织路由、DTO 和权限
│   └── platform-h5/           用户端 API，当前提供 Web 入口和健康探针
├── modules/                   业务 JAR，拥有用例、领域规则、Mapper 和迁移
│   ├── platform-agent/        Agent 创建和幂等
│   └── platform-product/      商品增删改查示例
└── shared/
    ├── platform-common/       纯 Java 响应和错误契约
    ├── platform-framework/    MVC、安全响应、追踪和 OpenAPI
    └── platform-infrastructure/   中间件装配和对象存储适配
frontend/                      独立前端应用的接入约定，当前模板未附带页面
deploy/                        Admin 与 H5 容器编排
~~~

前端应用单独构建、部署及回滚，静态产物不进 JAR。H5 在本文中指用户端 API。[前端接入](frontend/AGENTS.md)

Admin 显式导入 `AgentModule`，启用 `agent` 后由模块注册创建服务和 Mapper。Admin 负责路由与鉴权，Agent 内部独立校验名称和创建键，在同一事务内完成写入和幂等判断。商品示例由 `product-demo` 独立启用。H5 独立发布，当前不引入这两个业务。[功能职责](docs/rule/domain.md#多入口复用) · [模块接入指南](docs/rule/modules.md#模块接入清单)

## 核心能力

- **按需启动**。同一个 JAR 通过本地 YAML 选择中间件。默认启动无需连接外部服务，启用组件后会校验其必需端点。
- **持久化与分页**。MyBatis-Plus 提供单表 CRUD，Admin 启用 Agent 或商品时装配 MySQL 分页。业务模块可用 XML 表达自定义 SQL。[持久化开发规范](docs/rule/infrastructure.md#mybatis-plus-与分页)
- **统一接口与追踪**。业务 JSON 返回 `code`、`message`、`data`、`traceId`。原先读取 `success` 的客户端应按 HTTP 状态判断结果，再按 `code` 处理具体原因。响应头 `X-Trace-Id` 可关联服务端日志。
- **可重试的写入示例**。Agent 创建结合 MySQL 唯一约束和事务处理并发请求。同一创建者用相同键和名称重试会得到原资源 ID，换用不同名称则返回 409。
- **可执行的开发约束**。ArchUnit 检查公共模块的依赖方向，以及 Admin 和已接入业务的 Controller、Service 和领域分层。[开发约定](AGENTS.md)

## 构建与启动

准备 JDK 21，从仓库根目录进入 `backend/`，下文所有 Maven 和 Java 命令均在这里执行。首次构建需要下载 Maven 和依赖。构建开始时检查 JDK 至少为 21、Maven 至少为 3.9，以及 POM 中的重复依赖声明。

```sh
# macOS / Linux
cd backend
sh ./mvnw clean verify
java -jar applications/platform-admin/target/platform-admin-0.1.0-SNAPSHOT.jar "--spring.config.location=classpath:/,optional:file:./config/admin/"
```

```powershell
# Windows PowerShell
cd backend
.\mvnw.cmd clean verify
java -jar applications/platform-admin/target/platform-admin-0.1.0-SNAPSHOT.jar "--spring.config.location=classpath:/,optional:file:./config/admin/"
```

访问 `http://localhost:8080/actuator/health`，返回 HTTP 200 且 `status` 为 `UP` 即启动成功。要同时体验 H5，可在另一个终端为它指定端口。

```powershell
java -jar applications/platform-h5/target/platform-h5-0.1.0-SNAPSHOT.jar "--spring.config.location=classpath:/,optional:file:./config/h5/" --server.port=8081
```

两端默认监听 8080。`/actuator/health/liveness` 检查进程，`/actuator/health/readiness` 在 Admin 启用 Agent 或商品时还检查数据库。三个健康端点允许匿名 GET，部署时应限制管理网络的访问范围。

<details>
<summary>Windows 启动提示：Unable to establish loopback connection</summary>

若堆栈包含 `UnixDomainSockets.connect`，可在 `backend/` 下将 Java 的套接字目录临时指向当前可写目录。测试命令结束后恢复原环境变量。

```powershell
$previous = $env:JAVA_TOOL_OPTIONS
try {
    $env:JAVA_TOOL_OPTIONS = "$previous `"-Djdk.net.unixdomain.tmpdir=$PWD`""
    .\mvnw.cmd clean verify
} finally {
    $env:JAVA_TOOL_OPTIONS = $previous
}

java "-Djdk.net.unixdomain.tmpdir=$PWD" -jar applications/platform-admin/target/platform-admin-0.1.0-SNAPSHOT.jar "--spring.config.location=classpath:/,optional:file:./config/admin/"
```

</details>

## Docker 部署

从仓库根目录进入 `deploy/`，使用支持 BuildKit 的 Docker 和 Docker Compose 插件。镜像内使用 Maven Wrapper 编译，宿主机无需安装 JDK。旧部署迁移时沿用原 Compose 项目名（`docker compose -p <原项目名>`），避免目录改名导致重复创建服务。

| 部署方式 | 命令 | 默认宿主机端口 |
| --- | --- | --- |
| 仅 Admin | `docker compose up -d --build admin` | 8080 |
| 仅 H5 | `docker compose up -d --build h5` | 8081 |
| 两端一起 | `docker compose up -d --build` | Admin 8080、H5 8081 |

两端各运行一个容器，共用[构建文件](backend/Dockerfile)。Agent 随 Admin 发布，启用 `agent` profile 后开放业务接口；`backend/shared/` 中的模块作为依赖打包。只需构建某端镜像时，例如 H5，可执行 `docker build --build-arg APP_MODULE=platform-h5 -t java-common-h5 ../backend`。

默认空配置即可启动。需要中间件时，将[配置示例](backend/config/application.example.yml)复制到仓库下的 `backend/config/admin/application.yml` 或 `backend/config/h5/application.yml`，按需创建目录。[Compose](deploy/compose.yaml) 将对应目录只读挂载到各自的 `/app/config`。配置应允许容器用户（UID 10001）读取。连接地址填写容器可达的主机名；容器内的 `localhost` 指容器自身。

默认只绑定宿主机 `127.0.0.1`。需要经其他网卡访问时显式指定 `ADMIN_BIND`、`H5_BIND`，并限制访问来源。用 `ADMIN_PORT`、`H5_PORT` 调整宿主机端口。按本节部署时，应用应在容器内监听 8080，供端口映射和就绪探针使用。`docker compose ps` 可查看健康状态，`docker compose down` 移除本次部署。镜像构建跳过测试，发布前按下文运行 `clean verify`。

## 按需启用基础设施

将[本地 YAML 示例](backend/config/application.example.yml)复制为 `backend/config/admin/application.yml` 或 `backend/config/h5/application.yml`，填写对应段，在 `spring.profiles.active` 加入所需项并重启。上面的启动命令显式选择各端配置目录。旧布局的 `config/application.yml`、`config/admin/` 和 `config/h5/` 需按端迁移，检查目标文件后再复制，避免覆盖已有配置。默认列表为空，启用的组件缺少必需端点时启动失败。

| Profile | 启用行为及配置 |
| --- | --- |
| `mysql` | 单独启用只提供数据源 `spring.datasource.*`，不注册业务 Mapper、分页和迁移。 |
| `agent` | 仅 Admin。开放 Agent 接口，配置数据源与 `admin.security.*`。 |
| `product-demo` | 仅 Admin。开放商品 CRUD，使用同一套 Admin 数据源和 JWT 配置。 |
| `redis` | 用 `spring.data.redis.*` 配置 URL、单机、集群或哨兵，例如 `active: [redis]`。 |
| `elasticsearch` | 用 `spring.elasticsearch.uris` 配置客户端，按集群配置认证及 TLS。 |

### Admin 数据库迁移

`agent` 和 `product-demo` 都引入 `admin-business` 以及 `mysql`。Admin 统一装配分页、JWT 校验和 Flyway。默认从 [Admin 配置](backend/applications/platform-admin/src/main/resources/application.yml) 读取固定迁移清单，首次启用任一业务就会建好 Agent 和示例商品两张表。业务开关只注册对应的 Controller、鉴权链、Service 和 Mapper。后续切换业务无需变更迁移范围，关闭接口不会删除数据。

升级前检查目标库的 `flyway_schema_history`，保留备份和当前配置。

- 空库、仅有 V1 的库或已有 V1 和 V2 的库可按默认顺序迁移。**原来只启用 Agent 的库默认会新增示例表**。生产库若只允许 Agent 表，在首次升级前将该库的 `spring.flyway.locations` 固定为 `classpath:db/migration/agent`，并保持商品示例关闭。
- 旧演示库若只有 [V2](backend/modules/platform-product/src/main/resources/db/migration/product/V2__create_demo_product.sql)，可继续固定为 `classpath:db/migration/product` 并仅开商品。需要完整结构时，用新库执行默认迁移，停写后转入并核对商品数据，再切换连接。保留原库供回退，不篡改历史或跳过校验。

### 对象存储

默认关闭。使用私有 S3 兼容桶时，将示例中的 `platform.storage.enabled` 设为 `true`，提供 `STORAGE_ENDPOINT`、`STORAGE_BUCKET`、`STORAGE_ACCESS_KEY_ID` 和 `STORAGE_SECRET_ACCESS_KEY`，按需配置 `STORAGE_REGION`（默认 `us-east-1`）。应用使用路径式寻址，按端和环境分配独立 `prefix`，限制凭据只能操作所属前缀。

上传、读取和删除走 `endpoint`。下载域名不同时配置 `public-endpoint`，签名直接使用该地址。两个地址均为 HTTPS 源站地址，不带路径、凭据或查询参数。本地测试允许 `http://127.0.0.1` 加端口。启用时校验配置，实际权限和网络连通性需通过读写验证。[开发约束](docs/rule/infrastructure.md#对象存储) · [隔离联调](docs/verification.md#对象存储联调)

## 接口文档

Admin 和 H5 默认关闭 OpenAPI 与 Swagger UI。在所需应用的本地 YAML 中将 `docs` 加入 `spring.profiles.active`，重启后在该应用端口访问：

- Swagger UI 使用 `/swagger-ui.html`。
- OpenAPI JSON 使用 `/v3/api-docs`，YAML 使用 `/v3/api-docs.yaml`。

仅启用 `docs` 无需中间件。当前 H5 暂无业务接口。Admin 按实际启用的业务展示文档，参见[商品示例](#商品-crud-示例)和 [Agent 配置](#启用-agent-业务)。只需机器可读文档时，可设置 `springdoc.swagger-ui.enabled: false`。

文档端点启用后可匿名读取。仅在本机或受控环境启用；使用 UI 调试业务接口仍需该接口要求的令牌与权限。[OpenAPI 开发约定](docs/rule/http-api.md#openapi)

## 商品 CRUD 示例

[商品接口](./backend/applications/platform-admin/src/main/java/com/example/platform/admin/product/controller/ProductController.java)使用独立的[请求](./backend/applications/platform-admin/src/main/java/com/example/platform/admin/product/dto/request)、[响应](./backend/applications/platform-admin/src/main/java/com/example/platform/admin/product/dto/response)和[权限配置](./backend/applications/platform-admin/src/main/java/com/example/platform/admin/product/security)，由[业务模块](./backend/modules/platform-product)处理数据和规则。[集成测试](./backend/applications/platform-admin/src/test/java/com/example/platform/admin/product/controller/ProductCrudIT.java)覆盖完整流程。

示例默认关闭，使用独立的 MySQL 8.4 演示库。商品归属来自已验证的 JWT 签发方和主体。每人可以使用相同的商品编码，编码区分大小写，允许 1 至 32 个英文字母、数字、下划线或连字符。

**最快体验**。准备下文的[专用测试库变量](#mysql-集成测试)，在 `backend/` 运行以下命令。测试自动生成临时签名密钥和令牌，通过 Spring MVC 和 MySQL 执行完整流程，无需外部登录服务。测试会迁移 Agent 和商品表，商品样本随事务回滚。

```powershell
.\mvnw.cmd -pl applications/platform-admin -am -Pmysql-it "-Dit.test=ProductCrudIT" verify
```

**手动调用**。将[配置示例](backend/config/application.example.yml)复制到 `backend/config/admin/application.yml`，设 `active: [product-demo, docs]`，填写数据源与 `admin.security`，按[启动命令](#构建与启动)运行 Admin。查询需要 `product.read`，写入需要 `product.write`。可以使用 Swagger UI 的 Authorize，也可在 POSIX Shell 中用同时含两个 scope 的访问令牌执行以下命令。

```sh
base=http://127.0.0.1:8080/api/product/admin/products
auth="Authorization: Bearer ${TOKEN:?请设置访问令牌}"
curl -H "$auth" -H 'Content-Type: application/json' -d '{"name":"笔记本","priceCents":1299}' "$base/BOOK-1"
curl -H "$auth" "$base?page=1&size=20"
curl -H "$auth" "$base/BOOK-1"
curl -H "$auth" -H 'Content-Type: application/json' -d '{"name":"记事本","priceCents":999}' "$base/BOOK-1/update"
curl -H "$auth" -X POST "$base/BOOK-1/delete"
```

创建返回 201，重复编码返回 `409 / ALREADY_EXISTS`。更新同时提交名称和价格，按最后一次成功写入生效。名称去除首尾空白后为 1 至 100 个字符，价格为 0 至 2147483647 整数分。列表按编码升序，页码从 1 开始，每页最多 100 条。删除为物理删除，成功返回 200 和空的 `data`。无权访问的其他用户商品与不存在的商品均返回 404。

Agent 和商品同时运行时使用 `active: [agent, product-demo, docs]`，两个业务共用 Admin 签发方和受众，按各自 scope 授权。已有数据库升级请先核对 [Admin 数据库迁移](#admin-数据库迁移)。

## 启用 Agent 业务

创建专用 MySQL 8.4 LTS 数据库（InnoDB），账号须能执行 Flyway 迁移和业务读写。启用 `agent` profile，可在本地 YAML 配置，也可用 `--spring.profiles.active=agent` 启动 Admin。连接和鉴权参数可通过以下环境变量提供；使用变量时省略本地 YAML 对应键，避免空值覆盖。

Mapper XML 随同名接口加载，删除旧的 `mybatis.mapper-locations` 或 `mybatis-plus.mapper-locations` 业务路径覆盖。启用 Agent 时仍兼容 `AGENT_DB_*`、`agent.security.*` 和 `AGENT_JWT_*`。新部署统一使用 `spring.datasource.*` 和 `admin.security.*`，迁移时核对签发方与受众，保持资源归属一致。

| 环境变量 | 用途 |
| --- | --- |
| `SPRING_DATASOURCE_URL`、`SPRING_DATASOURCE_USERNAME`、`SPRING_DATASOURCE_PASSWORD` | JDBC 地址及凭据，如 `jdbc:mysql://localhost:3306/agent_platform` |
| `ADMIN_JWT_ISSUER`、`ADMIN_JWT_AUDIENCE` | 受信签发方、资源受众 |
| `ADMIN_JWT_JWK_SET_URI` | 发行方受信的 HTTPS JWKS 地址，启动时校验，资源服务仅验签 RS256 访问令牌。[地址限制与本地测试](docs/rule/security.md#jwks-地址) |

### 接口前缀

[公共根](backend/shared/platform-framework/src/main/resources/platform-web.yml) `platform.api.prefix` 默认 `/api`，[模块段](backend/applications/platform-admin/src/main/resources/application.yml) `platform.api.modules.agent` 默认 `agent`。若两项分别配置为 `/backend` 和 `assistants`，创建路径为 `/backend/assistants/admin/agents`。网关按访问端转发完整路径，运维端点独立。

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

测试会迁移并写入样本记录，使用临时签名密钥和本机公钥服务，验证 JWT、事务、同键并发、幂等重放、商品 CRUD、权限隔离及分页。Admin 测试上下文忽略系统环境中的部署配置，直接读取上述三个测试变量。打包后的 Admin 子进程只接收测试指定的环境变量和临时 YAML，验证前缀、跨实例重放、数据库不可用和迁移校验失败。

合并和发布设置 `CI=true`，提供同一组测试变量，在 `backend/` 运行 `sh ./mvnw clean verify` 自动启用集成测试并校验引擎版本。容器验证、覆盖率报告与性能测量见[验证与基线](docs/verification.md)。
