# HTTP 与 OpenAPI 约定

## 契约来源

阶段 0 使用候选原生协议。自研入口从首次实现开始按应用导出 OpenAPI，校验后在 `contracts/openapi/` 维护发布快照。每个操作标明稳定 operationId、调用主体、目标范围、所需权限、字段约束和拒绝响应。前端与 SDK 从快照生成类型。兼容升级优先增加可选字段，破坏性变化另发版本并提供迁移窗口。

## 路由与方法

保留 AccessCenter 路径，替换模板的 Admin/H5 路径拼接。以下为前缀及其子路径，网关、Controller、安全链和 OpenAPI 使用同一映射。未知路径不转发。网关路由不能代替各端身份和受众校验。

| 应用 | 路径归属 |
| --- | --- |
| Admin | `/api/v1/admin`、`/api/v1/integration/resources`，自助写入另用 `/api/v1/self` 并按本人资格授权 |
| Runtime | `/api/v1/me`、`/api/v1/authz`、`/api/v1/directory` |
| Open | [`/open/v1`](../integration/third-party.md#api)，只开放已批准契约 |

自研业务接口简单只读用 GET，复杂查询和写操作用 POST。POST 查询仍按只读用例处理。身份源协议和回调按各自规范。

## 请求与响应

- JSON 字段使用 lowerCamelCase，ID、时间和版本语义遵循[数据约定](../database/conventions.md)。区分字段省略与显式 null。对象归属按服务端核验结果确定。
- 自研业务 JSON 复用 HttpReplies 构造一层 `ApiResponse<T>`。code 为 OK 表示调用成功，业务结果在 data。失败保留 HTTP 状态与稳定错误码，data 为 null。message 只放公开说明。traceId 与响应头 `X-Trace-Id` 及日志一致。decisionId 标识判定，recordId 标识发布，均独立于追踪号和幂等键。
- 创建返回 201，普通成功 200。无正文、文件下载、事件流、OAuth/OIDC 和第三方约定回调不套业务响应。带正文的写接口在写入前检查媒体协商。发布包及受控写入按字段白名单处理。
- 管理列表默认 page=1、size=20，size 限 1–100，校验偏移溢出。data 含 page、size、records，按契约返回 total。高频[人员搜索](../integration/directory-api.md)用 cursor、limit，稳定排序，data 含 items、nextCursor，末页游标为 null。批量接口按输入键关联。

<a id="errors"></a>

## HTTP 状态

| 状态 | 处理 |
| --- | --- |
| 400 | 参数、结构或格式错误，修正后再提交 |
| 401 / 403 | 未通过身份验证 / 已认证但无调用资格 |
| 406 | 响应媒体类型不兼容，空正文，保留追踪头，无业务写入 |
| 409 | 版本、基线、并发或幂等冲突。按错误码刷新或重新预览 |
| 422 | 配置依赖、映射缺失或语义不兼容 |
| 429 | 限流，返回 Retry-After，调用方按预算退避 |
| 503 | 依赖不可用或无法完成判定，按[故障策略](../runtime/cache.md)处理 |

[鉴权业务拒绝](../integration/authorization-api.md)与[批量人员不可用](../integration/directory-api.md)属于各自的正常判定结果。协议或传输失败不得转换为允许。

## 并发和重试

需要幂等的写接口在 OpenAPI 标明 `Idempotency-Key`，条件变更同时声明预期版本及其作用域。只读查询无需幂等键。处理重试先复核身份和结果读取资格，再按[幂等范围](../database/conventions.md)识别同一次操作。相同成功请求返回原结果，不能因原写入已推进版本而重复执行。

超时后优先查询原结果，或保持相同内容和键重试已声明幂等的操作。禁止换键盲重试。发布另按[计划绑定](../integration/release-api.md)及[逐项去重](../database/releases.md)处理。
