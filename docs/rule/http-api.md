# HTTP 接口契约

## 路由与拦截

业务路径由公共根、业务模块段、访问端和资源组成。根路径 `platform.api.prefix` 默认在 `platform-web.yml` 定义，以斜杠开头、可有多段；`platform.api.modules.<业务>` 在应用的业务 profile 中定义。业务段全应用唯一、不同访问端共用，路径段使用小写字母、数字和连字符。Controller 和鉴权共用 `ApiPaths.ROOT` 与本端 Routes，网关向同一应用转发完整路径。

公共请求级逻辑归 `web/filter/`，依赖 MVC 处理器的拦截归 `web/interceptor/`，异常映射归 `web/advice/`。业务表达失败原因，访问端映射 HTTP；认证失败由安全过滤链处理。

业务 JSON 用 [HttpReplies](../../backend/src/main/java/com/example/platform/framework/web/HttpReplies.java) 读取响应追踪号并组装 `ApiResponse`。状态码、缓存及 Cookie 由接口控制。SSE、文件、空正文及 OpenAPI 文档保留各自协议。

## 请求方法

新增业务接口只声明 `GET` 或 `POST`。同一资源的多个 POST 操作用路径区分。已有[模型登记接口](../chat-enhancements-implementation.md#2-http-契约)为旧部署脚本保留 PUT。HEAD 和 CORS 预检 OPTIONS 由框架处理。

- 简单查询用 GET，短参数放在路径或查询串中，不使用请求体。
- 复杂筛选、长列表或编码后 URL 可能超限时用 POST 和 JSON 请求体。查询仍按查询权限授权，保持业务数据只读。
- 创建、更新、删除及其他改变业务状态的操作统一用 POST。按操作语义设置权限、状态码及适用的[幂等约束](consistency.md#幂等与重试)。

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

有响应正文的写接口声明成功媒体类型，在业务写入前完成协商。`Accept` 不兼容时返回空正文的 406，保留原协商头和 `X-Trace-Id`。受保护入口先执行安全链；例如 Admin 创建路径须先取得写权限，方法不符才返回 405 和 `Allow`。

## 响应字段

- 按用例定义响应 DTO，创建、列表和详情分别选取调用方需要且有权查看的字段。禁止直接返回持久化实体或整表字段映射。
- 新增或变更响应字段时核对[查询选列](infrastructure.md#mybatis-plus-与分页)、实际 JSON 与 OpenAPI 的字段集合，验证内部和敏感字段已排除。

## 分页接口

[会话列表和消息历史](../chat-v1.3.md#会话和历史)使用游标，客户端原样回传。以下规则适用于新增页码分页接口。

- 默认 `page=1`、`size=20`。入口校验 `page >= 1`、`1 <= size <= 100` 且 `(page - 1) * size` 可用 `long` 表示，非法值返回 `400 / VALIDATION_FAILED`。排序字段由服务端固定或从白名单映射。
- `ApiResponse.data` 使用本端分页 DTO，包含 `page`、`size`、`records`。公布是否返回 `total`，启用计数且超过末页时保留请求页码并返回空数组。关闭计数时省略 `total`，承诺 `hasNext` 时说明并验证判断依据。
- 用例把持久化结果转换为业务返回值。新增分页接口覆盖默认值、非法参数（含偏移溢出）、排序及响应字段。数据库排序和 COUNT 规则见[基础设施](infrastructure.md#mybatis-plus-与分页)。

## 错误码与验证

同一失败且调用方处理相同，复用[通用码](../../backend/src/main/java/com/example/platform/common/web/ApiError.java)。新增业务特有码由访问端实现 [ErrorCode](../../backend/src/main/java/com/example/platform/common/web/ErrorCode.java)，使用模块前缀及大写下划线命名。已发布的码（含 `KEY_CONFLICT` 等无模块前缀的值）保留原值和含义。

公布各接口的成功结果、特殊错误码及重试条件。客户端先看 HTTP 状态，再按已知 code 分支，未知码按状态类别处理。超时及 5xx 依幂等约定重试。用公开 URL 验证参数、状态、JSON 类型、码值、traceId 和协议头。变更前缀时同时验证鉴权与写入重放。

## OpenAPI

- 应用生成已启用的业务接口文档，当前扫描管理端与用户端 Controller。路径、方法和 DTO 优先从代码推导。注解归 Controller 或 HTTP DTO，用于补充权限、校验语义、幂等条件及特定错误；服务端注入参数从文档隐藏。
- 按实际 HTTP 状态、媒体类型和 Schema 描述响应。成功 JSON 保留 `ApiResponse<T>` 的实际数据类型，失败 JSON 的 Schema 将 `data` 声明为必填且类型为 `null`。无正文响应省略 content。OpenAPI JSON/YAML 直接返回原生格式。
- 保留 Spring MVC 映射、DTO、`@ResponseStatus` 和安全声明作为事实来源。[公共文档配置](../../backend/src/main/java/com/example/platform/framework/web/ApiDocumentation.java)根据请求体、参数及 Bearer 声明补全适用的错误响应。额外通用码用 `@ApiErrors`，业务特有码复用访问端的 HTTP 错误映射。同状态下合并错误说明，429 声明 `Retry-After`。不要在 Controller 逐个复制失败 Schema。
- 首次受理与幂等重放、SSE 与快照降级等特殊协议集中在[对话文档](../../backend/src/main/java/com/example/platform/h5/controller/chat/ChatApiDocs.java)。登录头及空对象请求见[用户文档](../../backend/src/main/java/com/example/platform/user/web/UserApiDocs.java)。变更后对照生成的 JSON 验证实际成功类型、鉴权、参数及空正文。
- `/v3/api-docs`、`/v3/api-docs.yaml`、`/v3/api-docs/swagger-config`、`/swagger-ui.html` 和 `/swagger-ui/**` 专用于接口文档。修改开关或路径时同步验证安全链、文档读取和业务鉴权。接口契约变更时核对生成结果及实际 HTTP 响应。[启用方式](../../README.md#接口文档)
