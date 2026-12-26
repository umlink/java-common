# HTTP 接口契约

## 路由与拦截

业务路径由公共根、业务模块段、访问端和资源组成。根路径 `platform.api.prefix` 默认在 `platform-web.yml` 定义，以斜杠开头、可有多段；`platform.api.modules.<业务>` 在业务配置中定义。业务段全应用唯一、不同访问端共用，路径段使用小写字母、数字和连字符。Controller 和鉴权共用 `ApiPaths.ROOT` 与本端 Routes，网关向同一应用转发完整路径。

公共请求级逻辑归 `web/filter/`，依赖 MVC 处理器的拦截归 `web/interceptor/`，异常映射归 `web/advice/`。业务表达失败原因，访问端映射 HTTP；认证失败由安全过滤链处理。

## 请求方法

项目自定义业务接口只声明 `GET` 或 `POST`。同一资源有多个 POST 操作时，用路径区分用途，例如 `/agents/search` 和 `/agents/update`。框架处理的 HEAD 和 CORS 预检 OPTIONS 属于协议行为。

- 简单只读查询用 GET，标识或少量短参数放在路径或查询串中，GET 不使用请求体。
- 查询条件较多、包含长列表或嵌套筛选，或编码后 URL 可能超过链路限制时，用 POST 并通过 JSON 请求体传参。此类接口仍按查询权限授权，保持业务数据只读。
- 创建、更新、删除及其他改变业务状态的操作统一用 POST。按操作语义设置权限、状态码及适用的幂等约束。

## 业务 JSON

Controller 用 `ApiResponse` 工厂包装一次。Actuator、HEAD、204/304、第三方回调及[文件与事件流](streaming-files.md)遵循各自协议。

| 字段 | 契约 |
| --- | --- |
| `code` | 成功为 `OK`，失败返回稳定错误码。202 表示已接受，最终结果由任务状态表达。 |
| `message` | 可公开的简短说明，排除堆栈、SQL、令牌和第三方原文。 |
| `data` | 成功时为结果或 null，失败为 null。需逐字段反馈时另行约定可选 `errors`，每项仅公开 field、code、message。 |
| `traceId` | 与本次响应头 `X-Trace-Id` 及日志一致。 |

```json
{"code":"OK","message":"成功","data":{"id":"agent-42"},"traceId":"4bf92f3577b34da6a3ce929d0e0e4736"}
```

创建用 201，普通成功用 200，无正文可用 204。按实际失败原因返回 400、401、403、404、409、412（`If-Match`）、429 或 503；适用时保留 `Retry-After`、`WWW-Authenticate`、`Allow` 等协议头。保留 MVC 和安全层已确定的状态；未细分的框架 4xx 用 `REQUEST_REJECTED`，未知故障用 500 和 `INTERNAL_ERROR`，仅在转换边界记录一次堆栈。[HTTP 语义](https://www.rfc-editor.org/rfc/rfc9110)

返回 `ApiResponse<T>` 或 `HttpEntity<ApiResponse<T>>` 的业务接口声明成功媒体类型。鉴权后，[MVC 拦截器](../../backend/src/main/java/com/example/platform/framework/web/interceptor/JsonResponseInterceptor.java)在参数绑定与业务调用前[协商](../../backend/src/main/java/com/example/platform/framework/web/JsonResponseNegotiation.java) UTF-8 JSON 并固定响应类型。忽略无法提供的字符集及媒体参数，仍允许 UTF-8 时正常响应。`application/json;q=0` 优先于通配符。协商失败时返回空正文的 406，保留原协商头和 `X-Trace-Id`。受保护入口先执行安全链。例如 Admin 创建路径须先取得写权限，方法不符才返回 405 和 `Allow`。

## 响应字段

- 按接口用例定义响应 DTO，每个字段须有明确的调用方用途并符合其可见范围。创建、列表和详情分别选取所需字段。禁止直接返回持久化实体或整表字段映射。
- 新增或变更响应字段时，核对实际 JSON 和 OpenAPI 的字段集合，覆盖内部字段或敏感字段的排除。同步核对[查询选列规则](infrastructure.md#mybatis-plus-与分页)。

## 分页接口

- 新增页码分页接口默认 `page=1`、`size=20`。入口校验 `page >= 1`、`1 <= size <= 100` 且 `(page - 1) * size` 可用 `long` 表示，非法值返回 `400 / VALIDATION_FAILED`。排序字段由服务端固定或从白名单映射。
- `ApiResponse.data` 使用本端分页 DTO，包含 `page`、`size`、`records`。公布是否返回 `total`，启用计数且超过末页时保留请求页码并返回空数组。关闭计数时省略 `total`，承诺 `hasNext` 时说明并验证判断依据。
- 用例把持久化结果转换为业务返回值，HTTP 契约使用项目 DTO。新增分页接口覆盖默认值、非法参数（含偏移溢出）、排序及响应字段。数据库排序和 COUNT 规则见[基础设施](infrastructure.md#mybatis-plus-与分页)。

开启事务时获取数据库连接发生暂时性故障，返回 `503 / SERVICE_UNAVAILABLE`。事务执行或提交异常不能据此判定未写入。结果未知时遵守[幂等与重试](consistency.md#幂等与重试)。操作与当前资源状态冲突可用 `409 / STATE_CONFLICT`，幂等键异参复用仍为 `409 / IDEMPOTENCY_KEY_REUSED`。

## 错误码与验证

同一失败且调用方处理相同，复用[通用码](../../backend/src/main/java/com/example/platform/common/web/ApiError.java)。业务特有码由访问端实现 [ErrorCode](../../backend/src/main/java/com/example/platform/common/web/ErrorCode.java)，使用模块前缀及大写下划线命名。已发布码可扩展，原值和含义保持稳定。

公布每个接口的成功、需特殊处理的错误码及重试条件。客户端先处理 HTTP 语义，再按已知 code 分支，未知码按 HTTP 状态类别处理。超时及 5xx 依幂等约定重试。用公开 URL 验证参数、状态、JSON 类型、码值、traceId 和协议头。变更前缀时同时验证鉴权与写入重放。现有接口见 [Agent 创建契约](../../backend/examples/agent-demo/README.md#创建-agent)。

## OpenAPI

- 应用生成已启用的业务接口文档，扫描 `com.example.platform.modules` 中已注册的业务 Controller。路径、方法和 DTO 优先从代码推导。注解归 Controller 或 HTTP DTO，用于补充权限、校验语义、幂等条件及特定错误；服务端注入参数从文档隐藏。
- 按实际 HTTP 状态、媒体类型和 Schema 描述响应。成功 JSON 保留 `ApiResponse<T>` 的实际数据类型，失败 JSON 的 Schema 将 `data` 声明为必填且类型为 `null`。无正文响应省略 content。OpenAPI JSON/YAML 直接返回原生格式。
- `/v3/api-docs`、`/v3/api-docs.yaml`、`/v3/api-docs/swagger-config`、`/swagger-ui.html` 和 `/swagger-ui/**` 专用于接口文档。修改开关或路径时同步验证安全链、文档读取和业务鉴权。接口契约变更时核对生成结果及实际 HTTP 响应。[启用方式](../../README.md#接口文档)

### 接入约定

普通 JSON 使用 `HttpReplies` 关联追踪头。写入前完成响应媒体协商。重复 JSON 字段、数字或布尔值冒充字符串、字符串冒充金额均应按请求错误处理。领域规则由业务所有者校验。

- 使用 `@ResponseStatus` 和具体泛型推导成功状态与数据。由 [ApiDocumentation](../../backend/src/main/java/com/example/platform/framework/web/documentation/ApiDocumentation.java) 按请求体、参数和 Bearer 声明补充适用的公共错误。接口只声明特有权限、幂等条件和 `@ApiErrors`，同状态的多个错误合并展示。
- 文件、SSE 和无正文接口单独描述实际协议，禁止全局套用 JSON 包装。新增接口检查生成的参数、隐藏身份、响应头、错误体及无正文状态，参考 [AgentDocsTest](../../backend/examples/agent-demo/src/test/java/com/example/platform/modules/agentdemo/AgentDocsTest.java)。
