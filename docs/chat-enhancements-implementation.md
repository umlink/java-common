# 聊天增强编码实施设计

2026-12-12 · 基线 [V1.3](chat-v1.3.md) · [需求与取舍](chat-enhancements.md)

本期在原 Spring Boot 应用和 H5 中支持按轮选模型、真实思考档位、图片与文本附件输入，默认回复文字。保留单活、租约、排队、终态、SSE 与主库快照。可选的[单张文生图](chat-image-generation-plan.md)使用独立模型和 V5 迁移。聊天模块的 [V6 迁移](../src/main/resources/db/migration/chat/V6__chat_attachment_mime_type.sql)扩展附件 MIME 字段以保存 Office 媒体类型。

## 1. 分工与存储

| 位置 | 改动 | 一致性要求 |
| --- | --- | --- |
| chat/config 与模型目录服务 | 部署配置声明受信目标、上游模型、接收方、密钥、已验证能力和输出上限字段。保留原 chat.model 作为内置 default | API 只公开可用选项。配置指纹不含密钥，变更目标、模型或能力使旧选择失效 |
| admin 与 chat_model | 通过管理 API 登记、改名、收窄能力或停用模型。ID 对应部署目标别名 | 管理员不能提交任意上游地址。只有已验证的能力可发布，普通账号不能写入 |
| chat_attachment | 附件 ID、owner、可空 session、私有对象键、展示名、类型、大小、状态及过期时间 | 状态和归属由主库判断。草稿绑定和删除用条件更新互斥 |
| chat_message | 增加有序附件 ID。最多四个规范 UUID，用逗号分隔，旧行为空 | 纯附件允许空正文。文件原文仅在构造上游请求时读取 |
| chat_run | 保存模型 ID、显示名、接收方、版本指纹和思考档位 | 历史来自受理快照。旧记录兼容原模型，重试复用原用户消息 |
| H5 | 扩展现有 API、useChatRun、输入框和消息卡片 | 同一操作只创建一个请求键。会话切换清理本地读取，不取消任务 |

输入能力使用 Flyway V4 迁移，保留旧脚本。模型和附件使用同一业务库，不增加队列、网关、通用文件管理或单独的管理端工程。

## 2. HTTP 契约

聊天路径相对 /api/chat/h5。所有接口校验 Bearer，账号由 issuer 和 subject 派生。以下仅列业务数据，HTTP JSON 保留原外层。

| 接口 | 输入与输出 |
| --- | --- |
| GET /models | 返回模型 ID、显示名、接收方、版本、图片和文本文件支持、思考选项。支持附件的模型同时返回可选的 `inputBudget`。`fileTypes.images`、`fileTypes.text`、`fileTypes.documents` 给出各类允许的小写扩展名，空数组表示关闭。缺省仅返回文字通道。带 includeImage=true 时同时返回可用的图片输出通道。存储未配置时不开放附件和生图 |
| POST /api/chat/admin/models/{id} | 兼容原 PUT 请求，使用相同的校验与保存逻辑。独立管理端 JWT 与 chat.model.write 权限。提交显示名、输出类型（默认 text）、图片输入开关、文本文件开关、允许档位、启停。GET 同集合列出模型配置 |
| POST /attachments | multipart 单个 file，成功 201，返回附件 ID、名称、媒体类型和大小。上传不建会话 |
| GET /attachments/{id}/access | purpose 仅允许 preview、original、download。只返回短期 GET 地址和过期时间。非图片仅可下载，越权与不存在均 404 |
| POST /sessions/start 和 /sessions/{id}/runs | 保持原响应，扩展如下。首发空正文时使用通用标题 |
| POST /runs/{id}/regenerate | 新请求键。未改选时省略模型、版本和档位，由服务端复核原选择。原配置失效时要求重选。显式改选才传新模型和版本。禁止替换原件。仅最新一次失败、中断或取消可用 |
| POST /runs/{id}/continue | [手动续写](../README.md#文本对话-api)复核原模型、接收方和原附件。V7 用 `continued_from` 唯一关联上一任务。保留原任务快照，历史分页只返回合并后的回复。 |
| GET /sessions/{id}/messages 和 /runs/{id} | 历史用户消息带有序附件元数据。回复和任务带模型、档位及可空的 `errorCode`，用于重开会话时恢复具体失败原因 |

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

默认档省略 reasoningEffort。跨接收方发送须部署策略允许且明确确认，在本次请求带上 allowProviderChange。历史文字可能含旧附件信息。只向模型发本轮指定的附件，用户可从同会话再次引用。历史不拼回旧文件字节或导入的文本。

## 3. 写入、调用与失败处理

1. H5 保存原请求全部字段。服务端先校验形状和身份，按会话与 clientRequestId 查重。增强请求的长度分隔摘要覆盖操作、正文或重试目标、模型、版本、档位、外发确认和附件顺序。旧文本调用保持旧摘要。同键异参 409。
2. 仅新请求占用原生成额度。ChatRunTransactions 在原短事务中锁定会话、再查重、检查单活与重试资格、确认模型和附件、绑定草稿、写用户消息与助手占位、保存任务选择。任一步失败整笔回滚。事务内不访问对象存储 和模型。
3. 认领后读取受理快照。ChatContextService 从最近 8 轮开始按问题序号向前读取，下一批数量翻倍，受 `max-history-scan` 总上限约束。预留本轮附件、系统、续写前缀与输出预算，在第一轮放不下的问答处停止。OpenAiChatModel 按协议组装本轮 user 内容块，并管理临时文件的生命周期。无文字时提供默认概述指令。调用前核对接收方、版本、授权、租约和截止时间。
4. OpenAiChatModel 发送模型真实名称和验证过的 reasoning_effort，仅在部署显式配置时发送输出上限字段。只让有效推理活动刷新空闲计时，不保存或输出推理原文。心跳不续期，整轮仍有硬上限。文字模型正常结束但没有非空白正文时，以 `FAILED / MODEL_ERROR` 收尾。允许手动重新生成，不自动重发，也不将失败轮次加入后续上下文。生图只按图片发布结果判定。拒绝或超时不改档自动重发。
5. 结果未知原样重放。原件失效时拒绝主动重试，重新上传走新消息。旧任务、已提交终态和历史关联保持不变。

[上下文压缩](chat-context-compaction-plan.md)默认关闭。启用后保留最近问答原文，历史摘要只作为不可信的会话内容。

## 4. 文件与资源

服务端按[文字对话配置](../README.md#文本对话-api)管理上下文。模型目录保留可选的 `inputBudget` 供旧客户端使用。扣除系统提示、输出预留及消息开销后的 `available` 用于装配本轮和历史。每张图消耗 `imageCost`，每个文本文件消耗文件字节数加 `textFileOverhead`。问题按 UTF-8 字节数计算，纯附件使用 `defaultPromptBytes`。估算值不能用于供应商计费。

H5 只检查附件格式、数量和大小。发送时服务端统一校验本轮问题、附件和续写前缀。恰好装满时允许发送，超限返回 `CONTEXT_LIMIT`，不创建新会话或任务，H5 保留问题和附件供调整。调整生效的上下文窗口或显式输出上限后，旧版本选择返回 `MODEL_CHANGED`，已受理请求仍可按原键核对。

每次上传一个文件，每轮最多 4 件、合计 10 MiB。文件选择器、拖放和粘贴均按模型返回的扩展名校验。完整清单由 [ChatFileType](../src/main/java/com/example/platform/chat/domain/ChatFileType.java) 维护。

| 类型 | 格式 | 单个上限 | 发送方式 |
| --- | --- | --- | --- |
| 图片 | JPG、JPEG、PNG、GIF、WebP | 5 MiB、1,600 万像素 | 取首帧预览，发给模型的图片重新编码为 JPEG 或 PNG |
| UTF-8 文本 | TXT、Markdown、CSV、TSV、JSON、JSONL、XML、YAML、日志、配置及常用代码文件 | 64 KiB | 作为用户文本块传入，实际可发送大小受剩余上下文限制 |
| 文档 | PDF、DOC、DOCX、PPT、PPTX | 5 MiB | 模型已开图片输入时采用图文混排解析，否则提取文字 |
| 表格和电子书 | XLS、XLSX、EPUB、MOBI | 5 MiB | 以 `user_data` 上传，由 DeepSeek 转换为 Markdown |

选择附件时只写入私有桶。受理消息后，生成任务将本轮文档、表格和电子书原件依次上传至模型同一服务的 Files API，按原顺序引用 `file_id`。本地预算只预留文件引用开销，解析后的实际内容由上游校验上下文。任务结束或中途失败时请求删除已取得 ID 的上游文件，上传时设置 1 小时过期以覆盖断线等情况。私有桶中的原件沿用会话保留策略。

PDF、Word、PowerPoint 在解析成功时按页计费，取消后上游仍可能完成解析并计费。手动重新生成、续写或再次引用会重新上传解析。H5 选取文档时提示原件去向。原问题含按页解析的文档或原问题尚未加载时，手动重新生成和续写前需确认重新上传，同键核对原请求不重复确认。参见 [DeepSeek 文件解析](https://api-docs.deepseek.com/zh-cn/guides/document_parsing/) 和 [Files API](https://api-docs.deepseek.com/zh-cn/guides/files_api/)。

- 使用独立上传超时，网关为 multipart 封装预留空间。
- 扩展名、内容、解码和尺寸在服务端校验。读取宽高先于整图解码。上游图片去元数据，按原尺寸重新编码后若超过 5 MiB，等比缩至最长边 1024 像素以内再编码一次。下载保留原件。日志不含文件、提示词、令牌和签名地址。
- 每实例最多同时解码两张图。上传无空位立即返回 429，已受理任务每张图最多等 2 秒，超时以 `TOO_MANY_REQUESTS` 中断。读取下一份附件前复核本地停止标记和租约，调用模型前再校验任务与凭证。
- 写入前登记临时记录。原件及图片所需的缩略图写入成功后才发布 ID。未绑定记录 24 小时过期，定时小批量标记并清理，失败下次重试。绑定后随会话保留。只在确认未绑定时删除。
- 附件访问单独鉴权。S3 私有读写，应用上传时生成缩略图，按需签名，下载使用 attachment。授权响应与文件响应均 no-store。已签发链接在期限内可被持有者使用，要求即时撤权的环境不启用直链。
- H5 选模型与档位不创建任务。手选值跟随当前文字草稿，加载旧消息或页面恢复不覆盖选择。文字发送受理后清除手选覆盖，下一轮从当前会话继承。切到不兼容模型保留草稿并阻止发送。按选择顺序上传，遇错停止并显示尚未上传的文件。移除未上传项后可以补选，或仅发送已成功的附件。展示纯附件消息，不自动打开模型 Markdown 的外链。

### 文档超时与运行指标

所有文档共用从任务认领开始计算的处理期限。整轮时限中预留一个 `model-idle` 窗口给模型回答，预留最多占总时限一半。默认整轮 120 秒，文件阶段截止于第 90 秒。超过文件期限或上游文件接口返回 408、504 时以 `DOCUMENT_TIMEOUT` 中断，已知的临时文件仍请求删除。模型使用剩余时间，不自动重发。

通过现有 Micrometer 注册表采集以下指标。保持原 Actuator 暴露范围，按实际部署接入监控。计时以应用观察到的阶段为准。

| 指标 | 用途 |
| --- | --- |
| `chat.queue.wait`、`chat.generation`、`chat.generation.first.text` | 本地队列等待、认领后工作线程执行耗时、从认领开始到首个非空文本片段的耗时。首段不含仅推理事件 |
| `chat.run.terminal`、`chat.delivery.degraded` | 按终态与原因记录已确认的状态变更。降级统计由流式切到快照的次数 |
| `chat.document.upload`、`chat.image.requests` | 前者按模型别名、用途和结果记录每次文档上传耗时和次数，后者按模型别名统计发起的生图调用 |
| `chat.model.duration`、`chat.image.duration` | 按模型别名和调用结果统计文字响应流读取与生图适配调用耗时。文字阶段包含本地队列背压，生图阶段不含存储。按同一时间窗计数，失败率用 FAILED 次数除以该阶段全部调用数。INTERRUPTED（含截断）、CLOSED（未取得调用终态）另列。业务最终结果看 `chat.run.terminal` |
| `chat.model.requests`、`chat.model.tokens` | 文字模型指标按 `operation=answer|summary` 区分普通回答和压缩。前者按模型别名统计用量与请求号是否可得，后者分 input、output、total 统计每次调用最后收到的各项用量。缺失项不计，不累加流式中间值 |

指标不包含提示词、附件名、用户和请求 ID。Token 的分项与合计不可相加。服务端没有可靠页数、实际结算价格或完整的取消计费回执，金额以供应商账单为准。

## 5. 验证与上线顺序

| 阶段 | 必测路径 | 通过条件 |
| --- | --- | --- |
| 模型 | 默认文本、两模型切换、禁用、真实出站档位、跨供应商 | 旧调用兼容，禁止项不产生上游请求，停用不改变历史 |
| 附件 | 合法图片和文本、超限与伪装、跨账号、跨会话、清理竞争 | 读写均检查归属，失效附件不能重新发送，历史无签名 |
| 多实例 | 首发、续聊、同键重发、取消、断线重连、旧终态 | 同键不重复生成，丢通知靠原 HTTP 快照恢复 |
| H5 | 仅附件、切模型、原样重发、回看和再次引用 | 不丢草稿，不隐式转发原件，刷新可恢复 |
| 部署 | 先迁移和全量升级后端，再上线 H5，最后开放目标能力 | 生产网关、真实模型、文件域名及真机验证后按能力开启 |

关闭新增模型入口时保留历史与下载权限。回退前先停止增强请求并等待在途任务结束。保留兼容的增量表和字段，不回滚或覆盖已执行脚本。

## 6. 启用与联调

内置 `default` 沿用 `chat.model`。配置私有存储后，可将 `chat.model-image-budget` 设为上游单图 token 上限以启用图片输入（默认 0，关闭），用 `chat.model-text-files: true` 启用文本文件（默认关闭）。再设置 `chat.model-deepseek-files: true` 启用文档解析。内置模型无需管理 API 登记。

其他目标在 `chat.catalog.targets.<别名>` 下同时配置 `text-files: true` 和 `deepseek-files: true`，管理登记时开启 `textFiles`。仅给支持 DeepSeek Files 的目标启用，默认关闭。服务端将目标 URL 末尾的 `/chat/completions` 替换为 `/files`，沿用该模型的密钥。

1. 添加其他模型时，在现有 chat 配置中按[示例](../config/application.example.yml)填写 `catalog.targets`，所有实例使用同一配置。每个别名对应一个完整的 Chat Completions URL。密钥从部署环境注入。先核对网关实际支持的 `efforts`，不支持则留空。`completion-tokens: true` 使用 `max_completion_tokens`，否则使用 `max_tokens`。每个文字目标可覆盖[部署的上下文与输出预算](../README.md#文本对话-api)。`image-budget` 取允许输入范围内的单图成本上界。
2. 根据实际数据接收方设定稳定的 `default-provider` 和 `provider`，不同接收方必须使用不同标识。旧记录按默认接收方处理，不应直接更换其归属。默认禁止跨接收方传历史。如需开放，在部署侧显式设置 `allow-provider-switch: true`。包含其他接收方已完成轮次的会话，每次发送都需要确认。
3. 附件可单独关闭。按 [RustFS 部署与验收](chat-storage.md)配置私有桶、S3 应用凭证、内部端点与浏览器签名域名。停用存储前先确认已有附件的访问和保留要求。
4. 管理 API 随 `chat` 和 `agent` 或 `h5-auth` 组合启用。使用具有 `chat.model.write` 的管理端令牌，向 `POST /api/chat/admin/models/vision` 提交下例完整配置。别名须匹配部署目标。启用记录对所有通过认证的 H5 用户可见。可用 `GET /api/chat/admin/models` 核对登记结果。停用时将 `enabled` 改为 `false`。

```json
{
  "displayName": "视觉模型",
  "supportsMultimodal": true,
  "textFiles": true,
  "reasoningEfforts": ["low", "high"],
  "enabled": true
}
```

`GET /api/chat/h5/models` 返回部署配置、管理登记和存储可用配置的交集。`MODEL_CHANGED` 需要刷新并重选。`CONTEXT_LIMIT` 需要缩短输入。仅有附件时发送 `"text": ""`。结果未确认时保留原请求键与全部字段，只有用户修改输入或明确确认跨接收方后才构造新请求。

增强冒烟可在 PATH 中提供 `rustfs`（已验证 1.0.7），或设置 `CHAT_TEST_RUSTFS_IMAGE` 使用[项目 Docker 镜像](../compose.rustfs.yaml)和独立的临时存储。还需支持 `--aws-sigv4` 的 curl、OpenSSL 和 JDK 的 keytool。脚本在回环地址启动带临时证书的真实 RustFS，使用临时数据目录和随机测试凭证。先按[双实例联调说明](../README.md#双实例联调)准备隔离测试库和 Redis。按 [H5 README](../web/h5/README.md) 安装前端依赖。若要同时验证浏览器交互，先在本机准备 Playwright 和 Chromium，设置 `CHAT_H5_PLAYWRIGHT` 指向 Playwright 模块入口的绝对路径。在仓库根目录执行以下命令。

```sh
npm --prefix web/h5 run lint
npm --prefix web/h5 test
npm --prefix web/h5 run build
sh ./mvnw -Ph5-web,mysql-it clean verify
CHAT_TEST_LOCAL_AUTH=1 CHAT_TEST_INPUTS=1 python3 src/test/scripts/chat_v13_smoke.py target/java-common-0.1.0-SNAPSHOT.jar
```

增强冒烟使用本地假模型，验证两实例上传与读取、签名预览和下载、匿名拒绝。增加 `CHAT_TEST_LINK_EXPIRY=1` 可验证逻辑删除前签发的预览、原件和下载链接到期后均返回 403。该检查等待签名自然到期，约需 5 分钟。上线前还需通过实际文件域名验收代理、过期拒绝和回收，并用实际模型核对档位、图片识别和费用限制。
