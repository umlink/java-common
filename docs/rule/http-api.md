# HTTP 接口契约

## 路由与拦截

业务路径由公共根、业务模块段、访问端和资源组成。根路径 `platform.api.prefix` 默认在 `platform-web.yml` 定义，以斜杠开头、可有多段；`platform.api.modules.<业务>` 在启动端业务 profile 中定义。同一网关下业务段唯一、两端共用，路径段使用小写字母、数字和连字符。Controller 和鉴权共用 `ApiPaths.ROOT` 与本端 Routes，网关按端转发完整路径。

公共请求级逻辑归 `web/filter/`，需访问 MVC 处理器时再引入拦截器，异常映射归 `web/advice/`。业务表达失败原因，访问端映射 HTTP；认证失败由安全过滤链处理。

## 请求方法

项目自定义业务接口只声明 `GET` 或 `POST`。同一资源有多个 POST 操作时，用路径区分用途，例如 `/agents/search` 和 `/agents/update`。框架处理的 HEAD 和 CORS 预检 OPTIONS 属于协议行为。

- 简单只读查询用 GET，标识或少量短参数放在路径或查询串中，GET 不使用请求体。
- 查询条件较多、包含长列表或嵌套筛选，或编码后 URL 可能超过链路限制时，用 POST 并通过 JSON 请求体传参。此类接口仍按查询权限授权，保持业务数据只读。
- 创建、更新、删除及其他改变业务状态的操作统一用 POST。按操作语义设置权限、状态码及适用的幂等约束。

## 业务 JSON

Controller 使用 [HttpReplies](../../backend/shared/platform-framework/src/main/java/com/example/platform/framework/web/HttpReplies.java) 读取当前请求的追踪头并构造一次 `ApiResponse<T>`，避免全局响应包装。Actuator、HEAD、204/304、第三方回调及[文件与事件流](streaming-files.md)遵循各自协议。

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

有响应正文的业务接口声明成功媒体类型。返回 `ApiResponse<T>` 或 `HttpEntity<ApiResponse<T>>` 的接口统一使用 UTF-8 JSON。MVC 拦截器在鉴权后、参数绑定和业务调用前检查 `Accept`，选择并固定响应类型。只接受其他字符集时拒绝请求，仍接受 UTF-8 时正常响应。文件、SSE 等其他返回类型按各自协议处理。`Accept` 不兼容时返回空正文的 406，保留原协商头和 `X-Trace-Id`。通配符不能覆盖更具体的排除条件，例如 `*/*, application/json;q=0` 排除 JSON。用[协商测试](../../backend/shared/platform-framework/src/test/java/com/example/platform/framework/web/JsonResponseNegotiationTest.java)验证匹配规则，用[入口测试](../../backend/applications/platform-admin/src/test/java/com/example/platform/admin/agent/PackagedAdminIT.java)验证拒绝后无写入。

受保护入口先执行安全链。例如 Admin 创建路径须先取得写权限，方法不符才返回 405 和 `Allow`。

[Jackson 输入设置](../../backend/shared/platform-framework/src/main/java/com/example/platform/framework/web/JsonInputConfig.java)拒绝重复字段、将数字或布尔值转换为字符串、将文本转换为 `BigDecimal`。商品价格必须为数值且可精确表示为整数分。未知字段沿用框架兼容策略。变更类型策略时用原始 JSON 验证拒绝、错误体和无写入，注意直接用对象序列化构造测试数据会丢掉重复字段。

## 响应字段

- 按接口用例定义响应 DTO，每个字段须有明确的调用方用途并符合其可见范围。创建、列表和详情分别选取所需字段。禁止直接返回持久化实体或整表字段映射。
- 新增或变更响应字段时，核对实际 JSON 和 OpenAPI 的字段集合，覆盖内部字段或敏感字段的排除。同步核对[查询选列规则](infrastructure.md#mybatis-plus-与分页)。

## 分页接口

- 新增页码分页接口默认 `page=1`、`size=20`。入口校验 `page >= 1`、`1 <= size <= 100` 且 `(page - 1) * size` 可用 `long` 表示，非法值返回 `400 / VALIDATION_FAILED`。排序字段由服务端固定或从白名单映射。
- `ApiResponse.data` 使用本端分页 DTO，包含 `page`、`size`、`records`。公布是否返回 `total`，启用计数且超过末页时保留请求页码并返回空数组。关闭计数时省略 `total`，承诺 `hasNext` 时说明并验证判断依据。
- 用例把持久化结果转换为业务返回值，HTTP 契约使用项目 DTO。新增分页接口覆盖默认值、非法参数（含偏移溢出）、排序及响应字段。数据库排序和 COUNT 规则见[基础设施](infrastructure.md#mybatis-plus-与分页)。

## 错误码与验证

同一失败且调用方处理相同，复用[通用码](../../backend/shared/platform-common/src/main/java/com/example/platform/common/web/ApiError.java)。业务特有码由访问端实现 [ErrorCode](../../backend/shared/platform-common/src/main/java/com/example/platform/common/web/ErrorCode.java)，使用模块前缀及大写下划线命名。已发布码可扩展，原值和含义保持稳定。

公布每个接口的成功、需特殊处理的错误码及重试条件。客户端先处理 HTTP 语义，再按已知 code 分支，未知码按 HTTP 状态类别处理。超时及 5xx 依幂等约定重试。用公开 URL 验证参数、状态、JSON 类型、码值、traceId 和协议头。变更前缀时同时验证鉴权与写入重放。现有接口见 [Agent 创建契约](../../README.md#创建-agent)。

## OpenAPI

- Admin 和 H5 各自生成已注册的业务接口。路径、方法和 DTO 优先从代码推导。注解归 Controller 或 HTTP DTO，用于补充权限、校验语义、幂等条件及特定错误；服务端注入参数从文档隐藏。
- [ApiDocumentation](../../backend/shared/platform-framework/src/main/java/com/example/platform/framework/web/documentation/ApiDocumentation.java) 只为 `ApiResponse<T>` 和 `HttpEntity<ApiResponse<T>>`（含 ResponseEntity）补充公共响应。按参数、请求体和 Bearer 声明推导 400、415、401，补充 406 空正文、500 与追踪头。用 `@ApiErrors` 列出操作可能返回的公共错误码，同一状态合并说明。若有业务自定义码，在该操作上用 OpenAPI 的 `@ApiResponse` 声明状态、码值和说明，引用 `ApiFailureSchema` 并核对生成结果。由 Spring MVC 映射和 `@ResponseStatus` 推导常规成功类型。多成功状态、额外响应头、文件或流协议按实际声明，避免逐接口复制公共注解。
- 请求 Schema 只声明对原始输入成立的约束。长度单位、规范化顺序和边界由规则所有者维护。名称先去除首尾空白再计 Unicode 码点，描述复用领域上限，避免用原始字符串的 `maxLength` 拒绝合法输入。幂等键按原值校验，可直接声明长度和格式。
- 按操作列出成功、已知失败和统一异常响应，描述状态、媒体类型、正文和客户端依赖的响应头。例如创建接口的 `500 / INTERNAL_ERROR` 复用错误 Schema，各响应声明 `X-Trace-Id`，401 还声明 `WWW-Authenticate`。成功 JSON 保留 `ApiResponse<T>` 的实际数据类型，失败 JSON 的 Schema 将 `data` 声明为必填且类型为 `null`。无正文响应省略 content。OpenAPI JSON/YAML 直接返回原生格式。
- 接口变更时，对照生成的文档与实际请求结果验证必填项、边界、状态码、响应头及正文。覆盖拒绝请求的副作用，例如[名称缺失时不调用创建服务](../../backend/applications/platform-admin/src/test/java/com/example/platform/admin/agent/controller/AgentDocsTest.java)。
- `/v3/api-docs`、`/v3/api-docs.yaml`、`/v3/api-docs/swagger-config`、`/swagger-ui.html` 和 `/swagger-ui/**` 专用于接口文档。修改开关或路径时同步验证安全链、文档读取和业务鉴权。[启用方式](../../README.md#接口文档)

## 写入冲突与临时故障

`409 / STATE_CONFLICT` 表示资源状态与操作冲突。幂等键被不同输入占用仍为 `409 / IDEMPOTENCY_KEY_REUSED`。开始事务时临时拿不到连接、[公钥服务不可用](security.md#公钥服务故障)返回 `503 / SERVICE_UNAVAILABLE`。调用端仍须根据具体操作的幂等契约重试。提交结果未知时先核对业务结果，不能根据 5xx 断定未写入。
