# 对话模型、思考档位与附件

内置 `default` 使用 `chat.model`。普通问答和文字模型切换无需附件存储。图片、文件输入和[单张文生图](chat-image-generation-plan.md)按需开启。部署步骤见[启用与联调](#6-启用与联调)。

## 1. 能力与数据归属

- 部署配置决定可用目标、实际模型、地址、密钥、接收方、预算和已核实的能力。管理员只能登记已配置的别名、设置显示名、收窄能力或停用。[模型目录](../backend/src/main/java/com/example/platform/chat/service/model/ChatModels.java)按部署、登记与存储配置的交集向已认证的 H5 用户开放能力。
- [V4](../backend/src/main/resources/db/migration/chat/V4__chat_inputs.sql) 用 `chat_model` 保存登记，`chat_attachment` 管理归属、私有对象键、状态和过期时间，`chat_message` 按顺序引用附件 ID。[V6](../backend/src/main/resources/db/migration/chat/V6__chat_attachment_mime_type.sql) 扩展 Office 文件的 MIME 字段。
- `chat_run` 固定受理时的模型 ID、显示名、接收方、版本指纹和思考档位。指纹不含密钥。更换目标、模型、接收方、有效能力或上下文与输出限制后，旧选择可能返回 `MODEL_CHANGED`，须刷新并重选。
- **升级旧库。** V4 之前的任务可能没有 `provider` 或 `model_id`。升级不会自动补录历史接收方，只能依据可核实的历史归属补录 `provider`。续聊、重试及压缩均使用已记录的接收方，缺失时按[跨接收方规则](#3-发送与外发确认)处理，不能用当前默认值推断。

## 2. HTTP 契约

H5 路径相对 `/api/chat/h5`，使用 Bearer 令牌。账号取自已验证的 issuer 与 subject。通用响应、状态码和任务操作见[对话 HTTP 接口](chat-v1.3.md#对话-http-接口)。

| 接口 | 约定 |
| --- | --- |
| `GET /models` | 返回 `modelId`、`displayName`、`provider`、`modelVersion`、`outputType`、`supportsMultimodal`、`textFiles`、`reasoningEfforts` 和可选的 `inputBudget`。`fileTypes` 下的 `images`、`text`、`documents` 为允许的小写扩展名数组，空数组表示关闭。默认只列文字输出，`includeImage=true` 同时列出生图模型 |
| `POST /attachments` | 单个 multipart 字段 `file`，成功返回 201 和 `id`、`fileName`、`mimeType`、`byteSize`。上传不建会话，不调用模型 |
| `GET /attachments/{id}/access` | `purpose` 取 `preview`、`original` 或 `download`，非图片仅允许下载。返回短期 GET 地址 `url` 与 `expiresAt`。无权或不可用返回 404 |
| `GET /api/chat/admin/models` | 使用具有 `chat.model.write` 的管理端 JWT 查看登记。返回的 `images`、逗号分隔的 `efforts` 对应写入时的 `supportsMultimodal`、`reasoningEfforts` |
| `POST /api/chat/admin/models/{id}` | 同一管理权限，按别名保存完整登记，必传 `displayName` 和 `reasoningEfforts`（无档位传 `[]`），兼容旧脚本的 PUT。示例见[启用与联调](#6-启用与联调) |

`POST /sessions/start` 与 `POST /sessions/{id}/runs` 接受相同的发送参数。显式指定模型须同时提交目录返回的版本。“模型默认”省略 `reasoningEffort`。仅发附件时传 `"text": ""`，首发标题为“附件对话”。

```json
{
  "clientRequestId": "send-001",
  "text": "请核对截图中的金额",
  "modelId": "vision",
  "modelVersion": "<来自模型列表的版本>",
  "reasoningEffort": "high",
  "attachmentIds": ["8bf16441-1182-423d-bb0c-195c84d327e2"]
}
```

历史用户消息带有序附件元数据。回复和任务查询带模型、档位及可空的 `errorCode`。手动重新生成默认复核原选择，可显式更换同类模型并提交新版本。续写沿用原选择。[V7](../backend/src/main/resources/db/migration/chat/V7__chat_continuation.sql) 关联上一任务，历史只展示合并后的回答。两种操作均复用原问题及附件，无需传 `attachmentIds`。重新生成传入非空附件列表返回 `400 VALIDATION_FAILED`。附件失效时须重新上传并发送新消息。

## 3. 发送与外发确认

1. 手选模型和档位只改变当前草稿，翻页不覆盖手选值。切换模型后保留附件，不兼容时阻止发送。文字发送受理后清除手选值，下一轮从会话继承。
2. 结果未确认时用原键、原参数重放。按[受理与查重规则](chat-v1.3.md#同一请求只创建一个任务)比较参数指纹。更改输出类型、档位、外发确认或附件顺序都属于异参。原有纯文字请求兼容旧指纹。
3. 仅发送本轮指定的原件。历史文字可能含附件信息，再次核对原件须在同会话主动引用。会话已有其他接收方的已完成文字问答，或重试时更换接收方，默认返回 `PROVIDER_BLOCKED`。部署允许切换时返回 `CONFIRM_PROVIDER`，用户确认材料范围与接收方后，换新键并传 `allowProviderChange: true`。条件仍满足时每次发送都须确认。
4. 旧记录缺少模型 ID 时，H5 按当前默认模型提示本次接收方，重新生成和[续写](chat-v1.3.md#发送与任务)时随确认提交该版本。历史接收方仍按原记录判断。无法确定本次接收方时停止确认，提示刷新。
5. 认领后在事务外读取文件。调用前复核模型、凭证、任务和期限。普通回答按选择传 `reasoning_effort`，只用正文或有效推理片段刷新空闲计时。心跳不续期，推理原文不写日志、历史或 SSE。正常结束却无非空白回答时记为 `FAILED / MODEL_ERROR`。失败不自动换档重发，未完成的问答不进入后续历史。

## 4. 文件与资源

相册选择器显式声明已支持的图片 MIME，并保留扩展名，供系统导出 JPEG、PNG 等受支持格式。图片上传以允许的扩展名和实际解码校验内容，浏览器的 MIME 声明仅作参考，避免相册转换后残留 `image/heic`、`image/heif` 等声明而误拒有效 JPEG。原件保持原字节，保存 MIME 使用校验后的格式。原始 HEIC/HEIF 仍需相册转换。大小与图片处理规则见下表。

JPEG 预览及模型输入在重新编码前应用 EXIF 方向，支持旋转和镜像；保存与下载的原件不变。H5 点击图片在当前页面打开全屏原图预览，关闭按钮或 Escape 返回对话，关闭时取消尚未完成的取址请求。

上传拒绝日志以 `chat_file_rejected` 的 `reason` 区分声明、模型能力、字节数、实际编码、解码失败。日志关联已有 traceId，不记录文件名与文件内容。

每轮不设固定附件数量上限，合计不超过 10 MiB，发送时仍需符合模型上下文预算。`attachmentIds` 按顺序提交不重复的标准小写 UUID。H5 选择、拖放和粘贴共用格式与大小检查，按序上传，遇错列出未上传项，移除后可补选或只发送成功项。服务端按[文件类型](../backend/src/main/java/com/example/platform/chat/domain/ChatFileType.java)校验扩展名、媒体类型和内容。

| 类型 | 单个上限 | 发给模型的内容 |
| --- | --- | --- |
| JPG、JPEG、PNG、GIF、WebP | 5 MiB，原图宽高各不超过 32,768 像素 | 原件完整保存，解码时降采样至不超过 1,600 万像素。首帧去除元数据，重新编码为 JPEG 或 PNG。若超过 5 MiB，等比缩至最长边不超过 1024 像素再编码一次 |
| UTF-8 文本、代码与配置 | 64 KiB | 按原顺序作为用户文本块传入 |
| PDF、DOC、DOCX、PPT、PPTX | 5 MiB | 启用图片输入时按图文混排解析，否则提取文字 |
| XLS、XLSX、EPUB、MOBI | 5 MiB | 以 `user_data` 上传解析 |

- **预算**　按[上下文预算](chat-v1.3.md#上下文预算)核算本轮问题、附件和续写前缀。`inputBudget.available` 已扣除系统、输出及消息开销。每张图占 `imageCost`，文本文件占文件字节加 `textFileOverhead`，文档仅预留引用开销，解析长度由上游检查。纯附件使用 `defaultPromptBytes`。恰好装满可发送，本地超限返回 `CONTEXT_LIMIT`，不创建会话或任务，保留草稿。
- **资源**　网关为单个 multipart 请求预留 6 MiB，上传单独设超时。按原图尺寸计算降采样参数，将解码结果控制在 1,600 万像素以内，并发配置见[附件资源](chat-v1.3.md#附件资源)。解码无空位时上传立即返回 `429 SYSTEM_BUSY`，已受理任务每张最多等 2 秒，超时以 `SYSTEM_BUSY` 中断。读取下一件前检查停止标记与租约。
- **存储**　先登记临时记录，原件及所需缩略图写完才发布 ID。绑定和清理以条件更新互斥。草稿 24 小时过期，已绑定原件随会话保留。授权和文件响应均为 `no-store`。签名、撤权限制及备份见[私有存储](chat-storage.md)。日志不得记录文件内容、提示词、令牌或签名地址。
- **外发与计费**　选择文档时只写私有桶，H5 提示发送去向。受理后依次将原件上传至同一服务的 [Files API](https://api-docs.deepseek.com/zh-cn/guides/files_api/)，按序引用 `file_id`。任务结束或失败时请求删除已知 ID，上传时另设 1 小时过期。[PDF、Word 和 PowerPoint 解析](https://api-docs.deepseek.com/zh-cn/guides/document_parsing/)成功后可能按页计费，取消也可能产生费用。重新生成、续写或再次引用会重新上传解析。原问题含按页文档或尚未加载时，重新生成和续写前需确认，同键核对不重复确认。

### 文档超时与运行指标

本轮全部文档共用一个处理期限。从整轮时限扣除回答预留时间，预留取 `model-idle` 与整轮时限一半的较小值。默认整轮 120 秒，文件阶段截至认领后第 90 秒。超时或文件接口返回 408、504 时以 `DOCUMENT_TIMEOUT` 中断，仍请求删除已知临时文件，不自动重传。

| Micrometer 指标 | 统计口径 |
| --- | --- |
| `chat.queue.wait`、`chat.generation`、`chat.generation.first.text` | 本地排队、生成执行及从认领到首个非空文字片段的耗时。纯推理事件不计入首段 |
| `chat.run.terminal`、`chat.delivery.degraded` | 已确认的终态变更及原因、切换到快照的次数 |
| `chat.document.upload`、`chat.image.requests` | 分模型统计文档上传次数、用途、耗时与结果，以及进入生图适配器的次数 |
| `chat.model.duration`、`chat.image.duration` | 分模型和结果统计调用耗时。文字流含本地队列背压，生图不含存储。阶段失败率按同一窗口内 FAILED 次数除以调用次数，INTERRUPTED 和 CLOSED 另列。业务结果看任务终态 |
| `chat.model.requests`、`chat.model.tokens` | 按 `operation=answer` 或 `summary` 区分回答和压缩。记录总用量与请求号是否可得，各调用只取最后上报的 input、output 和 total，缺项不计，分项与合计不可相加 |

沿用现有 Actuator 暴露范围。指标不含提示词、附件名、用户或请求 ID。估算量、调用次数和取消结果均不足以确定金额，以供应商账单为准。

## 5. 验证与上线顺序

| 验收场景 | 核对方法 |
| --- | --- |
| 模型与思考档位 | 同会话切换两个模型，核对受理记录和历史。用同一题比较两档，检查模型名、档位、输出上限及默认省略项。通过网关核对最终出站参数与供应商回执。HTTP 200、耗时和答案长度都不能证明透传，丢参、等效或未核实的档位不开放 |
| 推理等待 | 空闲 30 秒时连续返回有效推理片段 35 秒再发正文，检查不中断、无推理原文泄漏。只发心跳应超时 |
| 输入与外发 | 在图片、文本及 PDF 图表中埋入文件名和提示词未提及的校验值，核对只发附件及混合输入。检查换模型后不重发旧原件、主动引用只发所选材料 |
| 权限与故障 | 跨实例上传与读取，核对越权、过期、伪装、超限和绑定清理竞争。验证原键重放、附件换序冲突、排队后停用、取消和 Redis 降级。检查原件字节、匿名拒绝及签名到期 |
| 兼容与成本 | 复测旧文本调用，对比文字、图片和不同档位下的首字延迟、内存峰值、超时、截断率及用量。推理用量可用时单列，缺项保留未知 |

先迁移并升级全部后端，再部署 H5。经生产网关、真实模型、文件域名及真机验证后逐项开放。回退前停止新增请求，等在途任务结束。保留增量表、字段、历史与下载权限，勿覆盖或回滚已执行的迁移。

## 6. 启用与联调

1. 按[文本对话 API](../README.md#文本对话-api)准备基础环境。使用附件时配置[私有存储](chat-storage.md)。内置模型无需管理登记，`chat.model-image-budget` 设为单图 token 成本上界可启用图片输入，默认 0。文本文件用 `chat.model-text-files: true`，文档需再开 `chat.model-deepseek-files: true`，两项默认关闭。
2. 其他文字模型按[配置示例](../backend/config/application.example.yml)填写 `chat.catalog.targets.<别名>`，各实例配置一致。使用完整 Chat Completions URL 和部署环境注入的密钥。只配置已核实的 `efforts`，否则留空。显式设置输出上限时，`completion-tokens: true` 发送 `max_completion_tokens`，否则发 `max_tokens`。
3. 图片输入需 `images: true` 和正数 `image-budget`。文档需同时开启 `text-files` 与 `deepseek-files`，并登记 `textFiles: true`。仅用于支持 DeepSeek Files 的目标，URL 须以 `/chat/completions` 结尾且无查询串。服务端替换为 `/files` 并沿用模型密钥。
4. 为 `chat.catalog.default-provider` 与各目标的 `provider` 填写稳定的真实接收方标识。不同接收方不能共用标识。仅在允许跨接收方外发时设置 `chat.catalog.allow-provider-switch: true`。
5. 管理接口要求启用 `chat` 并同时启用 `agent` 或 `h5-auth`。用管理令牌向 `POST /api/chat/admin/models/vision` 提交完整登记，别名须匹配部署目标。用 `GET /api/chat/admin/models` 核对，停用时将 `enabled` 改为 `false`。

```json
{
  "displayName": "视觉模型",
  "supportsMultimodal": true,
  "textFiles": true,
  "reasoningEfforts": ["low", "high"],
  "enabled": true
}
```

按[双实例联调](../README.md#双实例联调)准备隔离测试库、Redis 和环境变量，按 [H5 README](../frontend/h5/README.md) 安装依赖。准备支持 `--aws-sigv4` 的 curl、OpenSSL 和 JDK 的 keytool。将 `rustfs` 加入 PATH，或设置 `CHAT_TEST_RUSTFS_IMAGE` 指向 [RustFS 镜像](../deploy/compose.rustfs.yaml)。脚本在回环地址启动临时 TLS 存储，使用隔离数据和随机凭证。

在仓库根目录执行下列命令。先安装 Nginx。若需浏览器验证，先安装 Playwright 和 Chromium，设置 `CHAT_H5_PLAYWRIGHT` 为 Playwright 模块入口的绝对路径。

```sh
npm --prefix frontend/h5 run lint
npm --prefix frontend/h5 test
npm --prefix frontend/h5 run build
cd backend
sh ./mvnw -Pmysql-it clean verify
CHAT_TEST_LOCAL_AUTH=1 CHAT_TEST_INPUTS=1 python3 src/test/scripts/chat_v13_smoke.py target/java-common-0.1.0-SNAPSHOT.jar
```

[冒烟脚本](../backend/src/test/scripts/chat_v13_smoke.py)使用本地假模型与真实 RustFS。增加 `CHAT_TEST_LINK_EXPIRY=1` 可等待约 5 分钟，检查逻辑删除前签发的预览、原件和下载链接到期后均返回 403。真实通道透传、实际费用和生产代理行为仍需单独验证。
