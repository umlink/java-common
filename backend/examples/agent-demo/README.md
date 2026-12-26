# Agent 幂等创建示例

先核对[示例数据库隔离](../../../docs/rule/infrastructure.md#示例数据库隔离)，在 `backend/` 执行 `sh ./mvnw -Pexamples clean package`。使用 JDK 21 和专用 MySQL 数据库，设置以下环境变量后执行：

```sh
java -jar target/build-examples/java-common-examples-0.1.0-SNAPSHOT.jar --spring.config.location=classpath:/ --spring.profiles.active=agent,docs
```

| 环境变量 | 用途 |
| --- | --- |
| `AGENT_DB_URL`、`AGENT_DB_USERNAME`、`AGENT_DB_PASSWORD` | 示例数据库，账号仅有该库迁移及业务读写权限 |
| `ADMIN_JWT_ISSUER`、`ADMIN_JWT_AUDIENCE`、`ADMIN_JWT_JWK_SET_URI` | 受信发行方、资源受众、HTTPS 公钥地址，使用 RS256 |

旧版部署可以继续使用 `agent.security.*`、`AGENT_JWT_ISSUER`、`AGENT_JWT_AUDIENCE`、`AGENT_JWT_JWK_SET_URI`。迁移后优先使用 `admin.security.*`。同一参数只保留一个配置来源。新旧版本使用相同的 [V1](src/main/resources/db/examples/agent/V1__create_agent.sql)，不要重建表或修改历史记录。旧配置如显式指定了 `spring.flyway.locations`，更新为 `classpath:db/examples/agent`，删除指向 `mybatis/agent` 的旧 XML 路径覆盖。

### 接口前缀

[公共根](../../src/main/resources/platform-web.yml) `platform.api.prefix` 默认 `/api`，[模块段](src/main/resources/examples/agent.yml) `platform.api.modules.agent` 默认 `agent`。若两项分别配置为 `/backend` 和 `assistants`，创建路径为 `/backend/assistants/admin/agents`。网关向同一应用转发完整路径，运维端点独立。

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

响应字段、错误码及媒体协商见 [HTTP 契约](../../../docs/rule/http-api.md)。
