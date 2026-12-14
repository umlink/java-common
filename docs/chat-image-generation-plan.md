# 单张文生图

默认关闭。H5 只在用户从“＋”选择“生成图片”后发起生图。普通文字问答和看图不会触发生图。当前支持每次用一段文字生成一张图片，暂不支持参考图编辑、批量生成或指定尺寸和质量。

## 1. 入口与模型

- 需要[私有存储](chat-storage.md)和已启用的独立图片模型。没有可用目标时隐藏入口，普通聊天仍可用。即使当前文字模型不能上传附件，只要有生图模型，用户仍可选择生图。
- [模型目录](chat-enhancements-implementation.md#2-http-契约)的 `outputType` 区分 `text` 与 `image`，缺省为 `text`。`supportsMultimodal` 只表示图片输入。同一上游提供两种协议时分开配置别名与地址，已登记别名不能直接改变输出类型。
- H5 用 `GET /api/chat/h5/models?includeImage=true` 获取两类模型。选择生图后显示图片模型和接收方，隐藏思考档位。有附件或上传未完成时保留草稿，须先处理附件。退出或发送受理后恢复文字选择，重新打开会话时从已加载的最近文字回复恢复，缺省用默认模型。

## 2. 启用与停用

1. 先完成 [V5 迁移](../backend/src/main/resources/db/migration/chat/V5__chat_image_output.sql)及全部后端、H5 升级。`chat_model` 与 `chat_run` 的 `output_type` 默认为 `text`，原文字记录保持兼容。保留默认模型、Redis 和[对话接纳开关](../README.md#文本对话-api)。
2. 为私有桶的 `generated/` 前缀配置应用读写删除权限和文件域名只读路由。实际核对写入、匿名拒绝、签名预览与下载。模型列表只检查存储配置，不探测存储连通性。
3. 在各实例的 `chat.catalog.targets` 下合并[示例中的 studio](../backend/config/application.example.yml)。设置 `output-type: image`，以 `CHAT_IMAGE_URL` 指定完整、无查询串的 HTTPS 生图接口，`CHAT_IMAGE_KEY`、`CHAT_IMAGE_MODEL`、`CHAT_IMAGE_PROVIDER` 分别提供密钥、模型名和真实接收方。使用 Compose 时须给应用显式注入这四项，RustFS 扩展只注入存储参数。
4. 在隔离环境设置调用次数与费用硬上限，核对同步响应、默认图片尺寸和延时。按[管理端启用条件](chat-enhancements-implementation.md#6-启用与联调)以具有 `chat.model.write` 的管理令牌向 `POST /api/chat/admin/models/studio` 提交完整登记。

```json
{
  "displayName": "画室",
  "outputType": "image",
  "supportsMultimodal": false,
  "textFiles": false,
  "reasoningEfforts": [],
  "enabled": true
}
```

确认带 `includeImage=true` 的目录中可见 `studio`，不带参数只列文字模型。按[外发规则](chat-enhancements-implementation.md#3-发送与外发确认)验证跨接收方确认，禁止用相同标识绕过策略。

**停用与回退**　用完整登记将 `enabled` 改为 `false`，旧页面也不能再创建该模型的任务。等待在途任务结束后再回退应用，保留私有桶、访问配置与历史下载能力。

## 3. HTTP 契约

沿用[对话 HTTP 接口](chat-v1.3.md#对话-http-接口)。首发和续聊分别调用 `POST /sessions/start` 与 `POST /sessions/{id}/runs`。请求须指定图片模型及目录版本，描述非空且受输入字节上限约束，禁止非空附件列表和思考档位。

```json
{
  "clientRequestId": "draw-001",
  "outputType": "image",
  "modelId": "studio",
  "modelVersion": "<来自模型列表的版本>",
  "text": "清晨的日式客厅，原木家具，窗外是庭院"
}
```

- 只向生图模型发送本轮描述。文字历史和接收方判断均排除已完成的生图轮次。用户可在同一会话主动引用生成图用于看图问答。
- 先查重再占额度。结果不明时原键原参重放，同键改变输出类型、描述或模型返回 409。受理和调用前检查目标、输出类型和版本，配置变化提示 `MODEL_CHANGED`，不回退到文字模型。图片指纹覆盖目标地址、模型、接收方和固定出图参数。
- 仅最新失败、中断或取消的回复可在确认后用新键调用 `POST /runs/{id}/regenerate`，仍须传 `"outputType": "image"`。沿用原选择可省略模型及版本，改选须为同类。成功后再画一张须另发新消息。
- 任务查询和取消返回的成功结果包含 `outputType=image`、`status=COMPLETED`、空 `text`、`snapshotSeq=0` 及一项 `attachments`。历史助手消息带同一附件的 `id`、`fileName`、`mimeType`、`byteSize`，不持久化宽高。

## 4. 保存与故障处理

[生图服务](../backend/src/main/java/com/example/platform/chat/service/run/ChatImageGeneration.java)沿用任务认领、续租与截止时间。事务外调用模型并校验结果，生成缩略图，以 `STAGING` 登记未绑定的临时附件，再写入原件和预览。

[收尾事务](../backend/src/main/java/com/example/platform/chat/service/run/ChatRunTransactions.java)依次锁会话和任务，复核占位、状态和租约。将附件转为 `READY`、绑定会话、清空过期时间、写助手消息附件 ID、提交成功并释放占位须一起完成。条件更新失败则回滚。提交后才通知订阅者。

| 场景 | 处理 |
| --- | --- |
| 取消与完成竞争 | 先提交的终态生效。取消后尽力中止请求，迟到图片不得挂到消息上。已完成则返回原图 |
| 原件写成但预览失败、收尾回滚 | 半成品不可访问，未绑定记录 24 小时后由清理任务处理，发布与清理互斥 |
| 提交结果未知 | 重新查主库核对任务及附件，不直接删除对象或再次调用模型 |
| 审核拒绝、结果无效 | 明确审核拒绝为 `FAILED / MODEL_REFUSED`。空结果、多张、格式错误或超限为 `FAILED / MODEL_ERROR`，不透传上游响应 |
| 超时、结果不明、实例退出或失租 | 中断或由回收器收尾，不重派。取消、超时及保存失败仍可能产生费用 |

## 5. 上游适配、容量与成本

- [同步适配器](../backend/src/main/java/com/example/platform/chat/provider/openai/OpenAiImageModel.java)发送 `model`、`prompt`、`n=1` 和 `Idempotency-Key: <runId>`，其余采用上游默认值。不重定向、不自动重画。只接收恰好一张 `data[0].b64_json`，不下载返回的 URL，不接受异步任务 ID。
- 响应实读最多 8 MiB，解码前限 Base64 长度，只允许不超过 5 MiB 的 JPEG 或 PNG。原图边长和降采样遵循[图片解码限制](chat-enhancements-implementation.md#4-文件与资源)。日志禁止包含响应体、描述、凭证或签名地址。
- 排队上限沿用[对话配置](chat-v1.3.md#资源限制与故障处理)，生图不使用文字流空闲计时。整轮默认 120 秒，预留两次存储超时和 3 秒收尾。存储超时为 15 秒时，模型最多约 87 秒，还要扣除调用前已用时间。
- 复用用户生成频率、活跃任务限额和执行器。每实例最多占用一个生图名额，无空位返回 `429 SYSTEM_BUSY`。未入队或执行结束时释放。默认四个生成槽位，单槽部署不能隔离文字请求。
- 网关或供应商负责硬额度。用任务 ID、可得的供应商请求号、终态、[调用次数与耗时](chat-enhancements-implementation.md#文档超时与运行指标)核对账单。幂等键不保证供应商去重或退款，文字 token 不能折算图片费用。

## 6. 前端和传输

SSE 仅发送心跳和 `terminal`，不发空增量、Base64 或签名地址。H5 在心跳到达且距上次核对至少 20 秒时查任务，默认 15 秒心跳下约每 30 秒一次。断流或连续 20 秒无心跳时按[恢复规则](chat-v1.3.md#按任务和版本合并数据终态优先)处理。心跳不代表进度或完成。

终态附件可先于历史显示，按消息与任务 ID 合并。任务已完成但缺少附件时显示“图片暂不可用”，保留终态。预览、查看和下载分别[申请短期地址](chat-storage.md#4-验收备份与切换)。预览加载失败且签名已到期时自动重取一次，仍失败可手动重载。下载失败只重取文件。禁止直接渲染供应商 URL 或自动加载 Markdown 外链图片。

## 7. 验收边界

[增强冒烟](chat-enhancements-implementation.md#6-启用与联调)使用模拟图片模型与真实 MySQL、Redis 和 RustFS，可选 Chromium。核对同键只调用一次、只发当前描述、跨实例恢复同一附件、匿名与越权拒绝、无效结果、取消及停用。另测新旧库兼容、失败清理、签名到期及普通文字、看图和档位回归。真实供应商审核、费用、时延和 iOS、Android 真机保存体验须上线前单独验证。
