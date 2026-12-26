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
│   └── platform-agent/        Agent 创建和幂等
├── examples/
│   ├── platform-product-demo/      可选商品 CRUD 示例
│   └── platform-transaction-demo/  可选订单和库存示例
└── shared/
    ├── platform-common/       纯 Java 响应和错误契约
    ├── platform-framework/    MVC、安全响应、追踪和 OpenAPI
    ├── platform-infrastructure/   MySQL、Redis 和 Elasticsearch 按需装配
    └── platform-storage/      对象存储接口和 S3 适配
frontend/                      独立前端应用的接入约定，当前模板未附带页面
deploy/                        Admin 与 H5 容器编排
~~~

前端应用单独构建、部署及回滚，静态产物不进 JAR。H5 在本文中指用户端 API。[前端接入](frontend/AGENTS.md)

Admin 在 [AgentConfig](backend/applications/platform-admin/src/main/java/com/example/platform/admin/agent/AgentConfig.java) 显式导入 `AgentModule`，启用 `agent` 后由模块注册创建服务和 Mapper。Admin 负责路由与鉴权，Agent 内部独立校验名称和创建键，在同一事务内完成写入和幂等判断。商品和交易示例分别按需构建，在独立演示库运行。H5 独立发布，默认不引入 Admin 业务。[功能职责](docs/rule/domain.md#多入口复用) · [模块接入指南](docs/rule/modules.md#模块接入清单)

## 核心能力

- **按需启动**。Admin 通过本地 YAML 选择中间件。H5 默认只打包 Web 入口。默认启动无需连接外部服务，启用组件后会校验其必需端点。
- **持久化与分页**。MyBatis-Plus 提供单表 CRUD，Admin 启用 Agent、商品或交易时装配 MySQL 分页。业务模块可用 XML 表达自定义 SQL。[持久化开发规范](docs/rule/infrastructure.md#mybatis-plus-与分页)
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

可选构建的输出目录相对各自的应用目录。构建开关选择依赖，运行开关选择要启用的业务。示例 JAR 不用于正式部署。

| 应用 | Maven 参数 | 输出目录 | 用途 |
| --- | --- | --- | --- |
| Admin / H5 | 无 | `target/` | 正式 Admin / 精简 H5 |
| Admin | `-Pproduct-demo` | `target-demo/` | [商品 CRUD](backend/examples/platform-product-demo/README.md) |
| Admin | `-Ptransaction-demo` | `target-transaction-demo/` | [订单、库存和多实例](backend/examples/platform-transaction-demo/README.md) |
| Admin | `"-Pproduct-demo,transaction-demo"` | `target-demo-transaction-demo/` | 联合验证 |
| Admin | `-Dadmin.mysql-only` | `target-mysql/` | 保留 MySQL 和迁移，去掉 Redis、Elasticsearch、S3 |
| H5 | `-Ph5-middleware` | `target-middleware/` | 全部中间件 |
| H5 | `-Ph5-mysql`、`-Ph5-redis`、`-Ph5-elasticsearch`、`-Ph5-storage` | `target-<组件>/` | 按需打包，可组合 |

例如只打包 Redis，在 `backend/` 执行以下命令。运行时还需启用 `redis` 并配置端点。

```sh
sh ./mvnw -pl applications/platform-h5 -am -Ph5-redis clean verify
```

组合使用 `-Ph5-mysql,h5-redis`，目录和 JAR 后缀按 mysql、redis、elasticsearch、storage 的固定顺序拼接，如 `target-mysql-redis/platform-h5-mysql-redis-0.1.0-SNAPSHOT.jar`。Admin 默认保留全部客户端，精简版与示例组合时 `-mysql` 位于示例后缀之前。以上选择只影响打包，显式启用缺少依赖的组件会拒绝启动。

升级构建脚本时，商品示例从 `target/` 改为 `target-demo/`，带中间件的 H5 改用 `target-middleware/platform-h5-middleware-0.1.0-SNAPSHOT.jar`。默认制品路径不变。首次升级清理旧输出，回退时同时恢复原构建命令、路径和配置。按目录精确取包，避免跨目录匹配。容量、恢复与压测见[验证指南](docs/verification.md#容量与恢复)，扩容、消息和拆分决策见[架构演进](docs/rule/modules.md#迭代与架构演进)。

原来使用全量中间件的 H5 可继续用 `-Ph5-middleware` 构建。改用精简包前先核对部署配置，回退时换回相应制品及原配置。

两端默认监听 8080。`/actuator/health/liveness` 检查进程，`/actuator/health/readiness` 在 Admin 启用 Agent、商品或交易时还检查数据库。Admin 业务默认等待连接池 2 秒，连接校验超时 1 秒。调整时为容器的 4 秒就绪探针留出余量。三个健康端点允许匿名 GET，部署时应限制管理网络的访问范围。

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

Compose 构建参数 `H5_MIDDLEWARE` 接受 `false`（默认）、`true`（全部）或逗号分隔的组件名。例如在 `deploy/` 执行 `H5_MIDDLEWARE=mysql,redis docker compose build h5`。Admin 仅打包 MySQL 时使用 `ADMIN_MYSQL_ONLY=true docker compose build admin`。切换依赖后重新构建镜像。

两端各运行一个容器，共用[构建文件](backend/Dockerfile)。Agent 随 Admin 发布，启用 `agent` profile 后开放业务接口；`backend/shared/` 中的模块作为依赖打包。只需构建某端镜像时，例如 H5，可执行 `docker build --build-arg APP_MODULE=platform-h5 -t java-common-h5 ../backend`。

默认空配置即可启动。需要中间件时，将[配置示例](backend/config/application.example.yml)复制到仓库下的 `backend/config/admin/application.yml` 或 `backend/config/h5/application.yml`，按需创建目录。[Compose](deploy/compose.yaml) 将对应目录只读挂载到各自的 `/app/config`。配置应允许容器用户（UID 10001）读取。连接地址填写容器可达的主机名；容器内的 `localhost` 指容器自身。

默认只绑定宿主机 `127.0.0.1`。需要经其他网卡访问时显式指定 `ADMIN_BIND`、`H5_BIND`，并限制访问来源。用 `ADMIN_PORT`、`H5_PORT` 调整宿主机端口。按本节部署时，应用应在容器内监听 8080，供端口映射和就绪探针使用。`docker compose ps` 可查看健康状态，`docker compose down` 移除本次部署。镜像构建跳过测试，发布前按下文运行 `clean verify`。

## 按需启用基础设施

将[本地 YAML 示例](backend/config/application.example.yml)复制为 `backend/config/admin/application.yml` 或 `backend/config/h5/application.yml`，填写对应段，在 `spring.profiles.active` 加入所需项并重启。上面的启动命令显式选择各端配置目录。旧布局的 `config/application.yml`、`config/admin/` 和 `config/h5/` 需按端迁移，检查目标文件后再复制，避免覆盖已有配置。默认列表为空。启用的组件缺少依赖、必需端点或客户端 Bean 时启动失败。配置文件中的环境变量须传给应用进程。Compose 仅挂载 YAML，使用占位符时通过本地覆盖文件的 `environment` 或 `env_file` 按端传入。

| Profile | 启用行为及配置 |
| --- | --- |
| `mysql` | 单独启用只提供数据源 `spring.datasource.*`，不注册业务 Mapper、分页和迁移。 |
| `agent` | 仅 Admin。开放 Agent 接口，配置数据源与 `admin.security.*`。 |
| `transaction-demo` | 仅[交易示例构建](backend/examples/platform-transaction-demo/README.md)。使用专用演示库，启用下单、取消和完成接口。 |
| `product-demo` | 仅[示例构建](#商品-crud-示例)。使用独立演示库，不加载旧 Agent 数据源别名。 |
| `redis` | 默认使用 Lettuce。用 `spring.data.redis.*` 配置 URL、单机、集群或哨兵，例如 `active: [redis]`。 |
| `elasticsearch` | 用 `spring.elasticsearch.uris` 配置客户端，按集群配置认证及 TLS。 |

### Admin 数据库迁移

正式 Admin 通过 `agent` 启用 MySQL、分页、JWT 和 Flyway。正式迁移从 `classpath:db/migration` 递归加载，当前仅有 [V1](backend/modules/platform-agent/src/main/resources/db/migration/agent/V1__create_agent.sql)。环境切换前先备份并核对 `flyway_schema_history`、目标库和账号权限。

单独启用 `mysql` 时默认不执行迁移。只启用[商品示例](#商品-crud-示例)时，Flyway 在独立演示库加载正式迁移和商品迁移。即使 Agent 接口已关闭，只要包内仍有 Agent，新演示库就会先执行 V1 再执行 V2。裁剪 Agent 后，新演示库只执行 V2。已有库按[独立移除业务](docs/rule/modules.md#独立移除业务)保留历史脚本。

- 空库及只有 V1 的正式库直接启动。不会新增商品、订单或库存示例表。
- 旧版已执行 V1、V2 的正式库保留原表、历史及校验和。将原 [V2](backend/examples/platform-product-demo/src/main/resources/db/examples/productdemo/V2__create_demo_product.sql) 按原名只读挂载到专用的历史迁移目录，在该库配置 `spring.flyway.locations=classpath:db/migration,filesystem:/app/legacy-migrations`，使 V2 继续参与校验。仅用于已应用 V2 的库，后续正式版本从 V3 起。不要将示例的后续脚本放入此目录。
- 仅 V2 的旧演示库可在示例构建中固定 `spring.flyway.locations=classpath:db/examples/productdemo` 并只启用商品。要联合演示时，用新库顺序执行 V1 和 V2，停写、转入并核对商品数据再切换连接，保留旧库供回退。

[配置示例](backend/config/application.example.yml) 包含可选的 Flyway 独立账号。生产环境将 DDL 权限交给迁移账号，运行账号只授予业务所需读写。若由部署任务统一迁移，确认完成后再以 `spring.flyway.enabled=false` 启动应用。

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

[完整例子和运行命令](backend/examples/platform-product-demo/README.md)包含领域、用例、Mapper、迁移、HTTP 入口、权限和测试。需要 Maven `-Pproduct-demo` 和 Spring `product-demo` 同时启用。示例复用 Admin 作为启动端，产物名为 `platform-admin-demo-0.1.0-SNAPSHOT.jar`，请勿用于正式发布。

## 启用 Agent 业务

创建专用 MySQL 8.4 LTS 数据库（InnoDB），账号须能执行 Flyway 迁移和业务读写。启用 `agent` profile，可在本地 YAML 配置，也可用 `--spring.profiles.active=agent` 启动 Admin。连接和鉴权参数可通过以下环境变量提供；使用变量时省略本地 YAML 对应键，避免空值覆盖。

Mapper XML 随同名接口加载，删除旧的 `mybatis.mapper-locations` 或 `mybatis-plus.mapper-locations` 业务路径覆盖。启用 Agent 时仍兼容 `AGENT_DB_*`、`agent.security.*` 和 `AGENT_JWT_*`。新部署统一使用 `spring.datasource.*` 和 `admin.security.*`，迁移时核对签发方与受众，保持资源归属一致。

| 环境变量 | 用途 |
| --- | --- |
| `SPRING_DATASOURCE_URL`、`SPRING_DATASOURCE_USERNAME`、`SPRING_DATASOURCE_PASSWORD` | JDBC 地址及凭据，如 `jdbc:mysql://localhost:3306/agent_platform` |
| `ADMIN_JWT_ISSUER`、`ADMIN_JWT_AUDIENCE` | 受信签发方、资源受众 |
| `ADMIN_JWT_JWK_SET_URI` | 发行方受信的 HTTPS JWKS 地址，启动时校验，资源服务仅验签 RS256 访问令牌。[地址限制与本地测试](docs/rule/security.md#jwks-地址) |

### 接口前缀

[公共根](backend/shared/platform-framework/src/main/resources/platform-web.yml) `platform.api.prefix` 默认 `/api`，[模块段](backend/applications/platform-admin/src/main/java/com/example/platform/admin/agent/AgentRoutes.java) `platform.api.modules.agent` 默认 `agent`。若两项分别配置为 `/backend` 和 `assistants`，创建路径为 `/backend/assistants/admin/agents`。网关按访问端转发完整路径，运维端点独立。

### 创建 Agent

`POST /api/agent/admin/agents`，JSON 请求示例 `{"name":"知识助手"}`。提交 `Authorization: Bearer <access-token>`（scope 为 `agent.write`）和 `Idempotency-Key`。若指定 `Accept`，应允许 UTF-8 JSON，如 `application/json`。仅接受其他字符集时返回 406，拒绝写入。

名称去除首尾空白后为 1–120 个 Unicode 码点，排除控制字符和未配对的 UTF-16 代理码元。幂等键为 1–100 个 ASCII 字母、数字或 `._:-`，区分大小写。以 issuer、subject 和创建键去重，保留初始名称至记录生命周期结束。

| HTTP | 结果 |
| --- | --- |
| 201 | `OK`；同一创建者同键同参重放得到相同的 `data.id` |
| 400 | `VALIDATION_FAILED`，名称、请求体或键无效 |
| 401 / 403 | `UNAUTHENTICATED` / `FORBIDDEN`，身份无效或权限不足。401 带 `WWW-Authenticate` |
| 405 | `METHOD_NOT_ALLOWED`，有权限但方法不符，返回 `Allow: POST` |
| 406 | Accept 不兼容，空正文、带 `X-Trace-Id`，无写入 |
| 409 | `IDEMPOTENCY_KEY_REUSED`，同键不同名称 |
| 415 | `UNSUPPORTED_MEDIA_TYPE`，请求的 `Content-Type` 不受支持，无写入 |
| 503 | `SERVICE_UNAVAILABLE`，公钥服务暂时不可用或开启事务时临时无法取得数据库连接。核对结果后按原幂等键重试。 |
| 500 | `INTERNAL_ERROR`，服务内部错误。重试同一创建请求时复用原幂等键和名称 |

响应字段、错误码及媒体协商见 [HTTP 契约](docs/rule/http-api.md)。

## MySQL 集成测试

默认构建覆盖领域和响应契约、模块边界、基础设施按需装配、BaseMapper 语句生成与参数绑定、JWT 验签与公钥轮换、请求追踪与异常日志脱敏，以及 H5 的健康状态和管理路由隔离。

数据库集成测试使用专用 MySQL 8.4 库（库名以 `_test` 结尾）。设置 `AGENT_TEST_DB_URL`、`AGENT_TEST_DB_USERNAME`、`AGENT_TEST_DB_PASSWORD`，然后运行：

```powershell
.\mvnw.cmd -Pmysql-it clean verify
```

测试会迁移并写入样本记录，使用临时签名密钥和本机公钥服务，验证 JWT、事务、同键并发、幂等重放与权限隔离。加上 `-Pproduct-demo` 时还会验证示例 CRUD 和分页。Admin 测试启动时隔离系统环境与 JVM 部署参数，直接读取上述三个测试变量。详见[数据库隔离](docs/verification.md#数据库隔离)。打包后的 Admin 子进程只接收测试指定的环境变量和临时 YAML，验证前缀、跨实例重放、数据库不可用和迁移校验失败。

合并和发布设置 `CI=true`，提供同一组测试变量，在 `backend/` 运行 `sh ./mvnw clean verify` 和 `sh ./mvnw "-Pproduct-demo,transaction-demo,h5-middleware" verify`，验证正式包和可选组合。已裁剪示例时从第二条命令移除对应的 profile，保留 `h5-middleware`。CI 自动选择保留的示例、运行集成测试并校验引擎版本。容器验证、覆盖率报告与性能测量见[验证与基线](docs/verification.md)。
