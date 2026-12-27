# 聊天架构与核心契约

一次发送创建一个生成任务，刷新、断网和切换实例都继续读取原任务。生成实例退出后保留已提交的内容，由用户决定是否再次生成。本文适用于当前 `chat` 模块，`v13` 仍是 Redis 键前缀的一部分。

[启用与联调](../README.md#文本对话-api) · [HTTP 接口](#对话-http-接口) · [上下文预算](#上下文预算) · [SSE 与恢复](#按任务和版本合并数据终态优先) · [故障验收](#验证正常链路重连与单实例故障) · [发布条件](#发布条件)

## 一次发送如何跨实例完成

![文字对话主链路，包含任务受理、模型调用、增量显示与快照恢复](chat-architecture.svg)

双实例指运行同一 Spring Boot 应用的两个进程。它们可以共用单个 MySQL 和单个 Redis，使用同一 Redis 命名空间，无需粘性会话。下文的主库指应用读写的 MySQL。实例 A 受理、认领并生成，实例 B 可同时为同一用户订阅或取消。断开 B 只释放订阅。

| 环节 | 职责 |
| --- | --- |
| [会话与历史](../backend/src/main/java/com/example/platform/chat/service/session/ChatSessionService.java) | 校验归属，分页返回会话或消息，管理标题与逻辑删除。 |
| [受理](../backend/src/main/java/com/example/platform/chat/service/run/ChatRunService.java)与[事务](../backend/src/main/java/com/example/platform/chat/service/run/ChatRunTransactions.java) | 原键查重、预留额度、占用会话、提交后投递。认领、续租、快照、取消与终态均由短事务裁决。 |
| [任务执行](../backend/src/main/java/com/example/platform/chat/service/run/ChatGenerationService.java) | 维护本实例的租约，调用[文字流处理](../backend/src/main/java/com/example/platform/chat/service/run/ChatTextOutput.java)或[图片生成](chat-image-generation-plan.md)，回收过期任务。 |
| [事件流](../backend/src/main/java/com/example/platform/chat/redis/RedisChatEventStore.java)与[订阅](../backend/src/main/java/com/example/platform/h5/stream/ChatStream.java) | Redis Streams 保存有限增量，SSE 按连接独立回放。正文、投递模式和终态以主库为准。 |

### 数据与可见性

[聊天迁移](../backend/src/main/resources/db/migration/chat/)共创建 7 张业务表。MySQL 使用 InnoDB，时间按 UTC 存储，精度到毫秒。服务端生成的资源 ID 以字符串返回。

| 表 | 约束 |
| --- | --- |
| `chat_session` | `owner_id` 来自认证主体。`active_run_id` 限制单会话同时只有一个活跃生成任务。列表按 `(updated_at, id)` 倒序。 |
| `chat_message` | `(session_id, message_seq)` 唯一。会话锁内分配序号，从 1 开始。新问题占两号，重新生成和续写各占一个助手消息号。 |
| `chat_run` | 每个助手消息对应唯一任务。`(session_id, client_request_id)` 唯一，`continued_from` 唯一关联被续写的任务。保存模型选择、租约、快照序号、错误及用量。 |
| `chat_model`、`chat_attachment` | [模型登记与附件](chat-enhancements-implementation.md)维护启用能力、归属和对象状态，消息只关联有序附件 ID。 |
| `chat_session_summary`、`chat_compaction_job` | [压缩](chat-context-compaction-plan.md)维护当前摘要、覆盖边界和独立的任务回执，不占用生成任务位置。 |

**删除会话。** 持锁检查本人会话，仍有生成任务时返回 `409 SESSION_BUSY`。删除只设置 `deleted_at`，保留消息、任务、摘要、已绑定的原件与预览。原键重放、查询、订阅和新签名申请均不可用，本人重复删除仍成功。已签发的链接在有效期内仍可访问，未绑定草稿按[存储规则](chat-storage.md#4-验收备份与切换)清理。

## 对话 HTTP 接口

[聊天接口](../backend/src/main/java/com/example/platform/h5/controller/chat/) 默认前缀为 `/api/chat/h5`。请求携带 Bearer JWT，按签发方和主体识别用户。会话、任务和附件按归属校验，不存在或无权访问均返回 404。响应遵循 [HTTP 契约](rule/http-api.md#业务-json)，错误定位使用 `traceId` 和 `X-Trace-Id`。SSE 和 204 单独处理。

### 会话和历史

| 方法与路径 | 输入与返回 |
| --- | --- |
| `POST /sessions` | 可选 `title`，创建空会话，返回 201 和会话信息。 |
| `POST /sessions/start` | 首次发送时原子创建会话、消息和任务，返回会话的 `id`、`title`、`createdAt`、`updatedAt`。从历史的 `activeRun` 恢复进行中的任务。 |
| `GET /sessions` | 返回不含正文的 `sessions`。下一页将 `nextBeforeUpdatedAt`、`nextBeforeId` 原样成对传为 `beforeUpdatedAt`、`beforeId`。 |
| `POST /sessions/{id}/rename` | `title` 不能空白。返回更新后的会话，排序时间不变。 |
| `POST /sessions/{id}/delete` | 逻辑删除成功返回 200，`data` 为 `null`。 |
| `GET /sessions/{id}/messages` | 按 `beforeMessageSeq` 向前翻页，返回页内正序的 `messages`、`nextBeforeMessageSeq` 和同一主库快照的 `activeRun`。 |

列表与历史的 `size` 默认 20，范围 1～100。游标为空表示没有下一页。手填标题最多 120 个 Unicode 码点，不含控制字符。首发标题合并空白后最多取前 12 个显示字符，截断时追加 `...`，总长仍受 120 码点限制。纯附件首发使用“附件对话”。

消息包含 `id`、`messageSeq`、`role`、`body`、`createdAt` 和附件元数据。回复另有 `runId`、`status`、`snapshotSeq`、`errorCode` 和模型信息。`messages[].finishedAt` 为对应任务的 UTC 结束时间，字符串不带偏移。用户消息、活动任务和无结束记录的消息返回 `null`，旧接口缺字段时 H5 隐藏时间。

### 发送与任务

首发和续聊提交 `text`、`clientRequestId`。纯附件可传空字符串。显式选择模型时成对提交 `modelId`、`modelVersion`。其他可选字段见[模型和附件契约](chat-enhancements-implementation.md#2-http-契约)与[生图契约](chat-image-generation-plan.md#3-http-契约)。

| 方法与路径 | 输入与返回 |
| --- | --- |
| `POST /sessions/{id}/runs` | 提交新问题，返回 `runId`、`status`、`userMessageId`、`assistantMessageId`。重新生成与续写返回相同结构。 |
| `GET /runs/{id}` | 返回同一版本的 `text`、`snapshotSeq`、`status`、`deliveryMode`、`errorCode`，以及 `runId`、`assistantMessageId`、模型、输出类型、附件和本轮 `usage`。 |
| `GET /runs/{id}/events` | 通过 SSE 续读，`Last-Event-ID` 传已应用的十进制序号。活跃且已降级返回 204。 |
| `POST /runs/{id}/cancel` | 请求停止，返回实际任务快照。允许重复调用，已完成时保留完成结果。 |
| `POST /runs/{id}/regenerate` | 仅最新的失败、中断或取消回复可重新生成。使用新键，复用原问题和附件，可明确改选兼容模型。 |
| `POST /runs/{id}/continue` | 仅最新且有正文的 `INTERRUPTED / OUTPUT_LIMIT` 文字回复可手动续写。使用新键，沿用原问题、模型、档位及附件。可传 `modelVersion` 校验目标版本，不能用它切换模型。 |

首发、续聊、重新生成和续写首次受理返回 202，同键同参重放返回 200，同键异参返回 `409 KEY_CONFLICT`。会话被占用返回 `409 SESSION_BUSY`。目标不是最新回复或状态不允许重试时返回 `409 RETRY_NOT_ALLOWED`。账号限流返回 `429 TOO_MANY_REQUESTS`。受理前发现本实例生成队列已满或生图名额已用完，返回 `429 SYSTEM_BUSY`，不新建会话或任务。两者均带 `Retry-After: 2`。依赖不可用返回 `503 SERVICE_UNAVAILABLE`。

续写旧记录时，若没有原模型 ID，服务端使用当前默认模型。确认跨接收方外发时，客户端应携带所确认的默认模型版本。版本已变化时返回 `400 MODEL_CHANGED`，不创建任务，刷新后须重新确认。旧客户端省略版本仍可续写，但无法核对确认后默认配置是否变化。

**结果未知时保留完整请求。** 超时、刷新凭证或响应丢失后，使用原键与原参数核实。重新生成和续写会再次调用模型，文档可能重新上传解析，均可能产生费用。续写只在历史展示合并后的回答，原任务仍可单独查询。

### 可选能力

| 接口 | 契约 |
| --- | --- |
| `GET /models`、`POST /attachments`、`GET /attachments/{id}/access` | [可用模型、上传和授权访问](chat-enhancements-implementation.md#2-http-契约)。`includeImage=true` 同时列出图片输出目标。 |
| `GET /sessions/{id}/context` | 按 `modelId`（默认 `default`）查看已保存历史的预计占用、覆盖情况和上次已结束文字任务的用量，不计草稿和本次附件，不调用模型。 |
| `POST /sessions/{id}/compact` | 启用后可手动压缩，独立受理并返回 202、`jobId` 和 `statusUrl`。同键重放仍返回 202。 |
| `GET /sessions/{id}/context?jobId=…` | 只查指定压缩任务，详见[压缩接口](chat-context-compaction-plan.md#5-h5-与-http-契约)。 |

用量缺失时 `usage` 为 `null`，部分上报时 `promptTokens`、`completionTokens`、`totalTokens` 各自可空。估算量与上游实际用量分开，输入、输出不能再与合计相加。

上下文预览、历史截取和自动压缩按同一口径估算。新完成的普通文字轮按问题、可见回答和两条消息的封装开销求和。问题按 UTF-8 字节数估算，以上游整次输入 Token 为上限，避免从中扣除历史估算造成低估。回答从输出量中扣除上游报告的 `completion_tokens_details.reasoning_tokens`，上限为回答的 UTF-8 字节数。长问题可能使历史更早截取或压缩。估算只用于规划后续上下文，原始 `usage` 保持不变。

部署时执行 [V11 迁移](../backend/src/main/resources/db/migration/chat/V11__chat_history_tokens.sql)，新增可空的 `chat_run.history_tokens`。同一模型版本复用已保存的每轮估算，旧记录不回填或重算。模型版本不匹配、缺少有效输入或可见输出用量、带附件或续写的轮次沿用字节估算。回滚应用可保留该列。

## 上下文预算

[ChatContextService](../backend/src/main/java/com/example/platform/chat/service/context/ChatContextService.java) 先校验问题长度。缺少 `text`、无附件且问题空白、问题超过输入字节上限均返回 `400 VALIDATION_FAILED`。再为系统提示、消息封装、回答、本轮问题、附件及续写前缀和指令预留空间。本轮新增文字按 UTF-8 字节保守估算，文档解析后的实际长度由上游校验。本轮超出上下文预算返回 `400 CONTEXT_LIMIT`，不受理、不自动截断。

只加载早于当前问题的已完成文字问答，按问题序号从近到远读取，首批 8 轮，后续批量翻倍。到第一轮放不下或达到 `chat.max-history-scan`（默认 100）即停，按正序交给模型。重新生成和续写按原问题截断，历史不重复拼接问题或重传附件。启用摘要后遵循[连续覆盖与回退](chat-context-compaction-plan.md#3-增量算法)。

[模型预算](../backend/src/main/java/com/example/platform/chat/config/ChatCatalog.java)优先使用 `chat.catalog.targets.<id>` 下的配置，其次使用 `chat` 下的同名字段。所有实例保持一致，启动和发送时不联网探测。

| 配置 | 两级均未设置时 |
| --- | --- |
| `context-tokens` | 对 `api.deepseek.com` 的 `deepseek-flash`、`deepseek-v4-pro` 内置 1,048,576，其余目标按 16,384 估算。 |
| `max-output-tokens` | 本地为回答预留窗口的 1/8，普通请求省略 `max_tokens` 和 `max_completion_tokens`。显式值同时用于预留与请求，须小于窗口。 |

较大窗口可能携带更多历史并增加用量。默认问题上限 64 KiB，每次生成最多新增 256 KiB 正文，分别由 `chat.max-input-bytes`、`chat.max-output-bytes` 控制。

## 同一请求只创建一个任务

1. **校验与查重。** `clientRequestId` 为 1～100 个 ASCII 字母、数字或 `._:-`，区分大小写。首发按主体和键派生会话 ID。按会话和键查主库，比较[参数指纹](../backend/src/main/java/com/example/platform/chat/domain/ChatInputs.java)，包括操作、会话、正文或目标任务、输出类型、选定模型与版本、档位、附件顺序和外发确认。重放也必须校验归属。
2. **预留与写入。** 未命中才预留额度。预留失败时复查同键请求是否已经提交。受理事务使用 `READ COMMITTED`，锁定会话后再次查重，再检查占位、重试资格、模型与附件。首发同时建会话。消息、任务、附件绑定、序号和会话占位一起提交。唯一键竞争先回滚再复查。
3. **提交后投递。** 交给本实例有界执行器，拒绝时在独立事务中断任务并清除占位。生成、续租、订阅读写分别限制并发。事务内不等待 Redis、模型、对象存储或浏览器。

### 合法状态转换

| 转换 | 条件与结果 |
| --- | --- |
| `PENDING → RUNNING` | 在配置的排队期限内成功认领，写入实例标识、租约和整轮截止时间。 |
| `PENDING → INTERRUPTED` | 排队超时 `QUEUE_TIMEOUT` 或投递拒绝 `EXECUTOR_REJECTED`，不调用模型。 |
| `PENDING / RUNNING → CANCELLED` | 本人停止尚未过期的活跃任务，`USER_CANCELLED`，保留最后已提交内容。 |
| `RUNNING → COMPLETED` | 文字收到 `stop` 或 `end_turn` 且本次新增有效正文，或生图成功发布一份附件。 |
| `RUNNING → FAILED` | 明确拒绝 `MODEL_REFUSED`，无有效新增正文或确定性模型错误 `MODEL_ERROR`。 |
| `RUNNING → INTERRUPTED` | 输出截断、超时、失租、依赖中断或无法确认调用结果。 |

[上游结束原因](../backend/src/main/java/com/example/platform/chat/provider/openai/OpenAiChatModel.java)中，`length`、`max_tokens` 和本地新增字节超限对应 `OUTPUT_LIMIT`。上下文耗尽、无结束信号、未知结束信号分别对应 `CONTEXT_LIMIT`、`STREAM_BROKEN`、`UNKNOWN_FINISH`。文档处理超时为 `DOCUMENT_TIMEOUT`。文字或生图模型返回 HTTP 408、504 或响应超时为 `MODEL_TIMEOUT`，上游 HTTP 429 为 `TOO_MANY_REQUESTS`。这些任务以 `INTERRUPTED` 结束，区别于受理前直接返回的 HTTP 429。不自动续写或重发生成请求。

收到完整结束帧后继续读取用量。若此后连接意外断开，保留已确认的结束原因和已收到的用量。正常结束和输出截断仍会保存最后一批正文。显式错误、拒绝、SSE 帧超限、JSON 解析失败、超时、取消和失租仍按各自规则处理。

### 租约、收尾和提交结果未知

每次启动生成唯一实例标识。先锁任务，再读数据库时间。认领提交确认后才能执行。外发前复核模型、凭证有效期和剩余时间，Redis 准入返回后再查主库确认任务仍在运行且归属本实例。取消和外部调用无法原子提交，已发出的请求仍可能计费。进程退出后不接管、不重派。

续租、保存快照和生成者收尾均要求当前实例仍拥有有效的运行中任务。租约不超过整轮截止，已覆盖整轮时仅核验资格。本地从已确认认领或续租的请求发出时刻按单调时钟保守计时并扣除安全余量。失租、取消或超过安全期限即停止。

文字生成在读取结束后先关闭模型连接并释放附件名额，再提交终态。收尾按会话、任务、回复顺序加锁。仅保存快照时从任务开始。先确认占位，再判定过期，最后处理合法终态。正文、序号、状态、原因、用量及结束时间同事务提交。只清除本任务的占位，四种终态均不可回退。回收器按排队和租约截止索引分批扫描，锁后复核。

| 结果不明的阶段 | 恢复方式 |
| --- | --- |
| 受理 | 明确回滚释放预留。提交不明用新事务锁定会话，按原键核实。未能确认时不重复投递，不盲目释放。 |
| 认领与续租 | 认领不明禁止调用。续租不明不延长本地有效期，超过已确认的期限即停。 |
| 快照与降级 | 核对主库的状态、模式、正文与序号。仍合法且未覆盖时补写，旧快照不能覆盖新版本。 |
| 完成与取消 | 重新读取主库。已有终态采用现有结果，仍活跃时按原条件收尾。不得因响应丢失改写已提交结果。 |

## 快照和 SSE

普通发送和重新生成从空正文、`snapshotSeq=0` 开始。**续写的序号 0 已包含原回复**，只对新增后缀编号和计量。每个任务的 `seq` 从 1 连续递增，与会话内的 `messageSeq` 分开。

- 单一生成线程先合批，再追加正文并编号。只将完整的已编号前缀与其末段序号一起保存。待合批尾段不进快照。正文变化才周期写入，成功或输出截断时先刷尾批再提交最终快照。生成实例仍持有有效租约时，模型断流或空闲超时也随终态保存已编号前缀。进程退出后只能恢复已提交的快照。
- [事件流](../backend/src/main/java/com/example/platform/chat/redis/RedisChatEventStore.java)使用 `<namespace>:chat:v13:run:<runId>`。增量的 Redis ID 为 `n-0`，每个订阅者从已应用位置独立读。写入和设置过期时间在同一脚本中完成。
- 仅 `STREAM` 任务在确认终态提交后尽力写通知。用 Redis 自动 ID，避免取消时快照落后于已发增量导致 ID 倒退。通知写入失败不改数据库。
- 订阅先查归属和主库状态。已终结直接发 `terminal`，仍活跃且已降级返回 204。读取期间定期只查状态以补偿通知丢失。连接不超过令牌剩余时间或订阅时限。

### 事件格式

`delta` 的 SSE `id` 是十进制业务序号。`terminal` 不带 SSE `id`，仅通知查询终态。注释心跳不推进序号。每帧以空行结束。

```text
id: 3
event: delta
data: {"runId":"r7","seq":3,"text":"100元。"}

event: terminal
data: {"runId":"r7","status":"COMPLETED","errorCode":null}

```

## 按任务和版本合并数据，终态优先

H5 通过带 Bearer 请求头的 Fetch 读取 SSE。[解帧](../frontend/h5/src/api/chatStream.ts)按 UTF-8 流式解码，保留半帧，处理 CR、LF、CRLF 和多行 `data`。[恢复逻辑](../frontend/h5/src/hooks/followChatRun.ts)与[状态合并](../frontend/h5/src/state/chatRunReducer.ts)分离。

| 情况 | 客户端处理 |
| --- | --- |
| 打开或恢复会话 | 历史中有 `activeRun` 时先查任务，再从同一快照的 `text` 和 `snapshotSeq` 续读。每页只保留一个有效订阅和一个在途恢复查询。 |
| 收到增量 | 校验任务 ID，只追加下一连续段，应用成功后推进序号。重复丢弃，缺段立即停流。 |
| 缺段或裁剪 | 保留连续前缀，退避查快照直至覆盖缺失段或任务终结。例如“总价”后跳过“不是”直接收到“100元”，不能拼接。 |
| 活跃任务降级 | 收到 204 后查快照，`SNAPSHOT_ONLY` 按 HTTP 轮询。同序号仍处理模式与状态变化，同一任务不反切。 |
| 终态或取消 | `terminal` 触发任务查询。若刷新历史时，同一任务和助手消息已是终态，且该任务不再活跃，则停止跟随并使用历史结果，无需等待任务查询恢复。取消成功直接采用返回快照，结果不明才重新核对。终态整体替换正文与附件，即使更短或为空。锁定后丢弃迟到的历史、增量和查询。 |
| 静默、EOF 或断网 | 均不代表完成。文字忽略心跳，20 秒无有效进展时中止本地读取。图片没有正文增量，按[图片心跳规则](chat-image-generation-plan.md#6-前端和传输)保留连接并核对状态。 |
| 读取失败 | 网络中断、超时、408、429 和 5xx 可退避，优先遵循 `Retry-After`。明确的协议错误或任务、助手消息 ID 错配停止自动读取并保留正文。收到无法解码的写入成功响应仍须按原键核实。 |

切换账号、会话或任务时取消本地读取与定时器，使旧响应失效。离开页面不取消生成。凭证刷新遵循[用户登录契约](h5-user-auth.md)，失败后停止恢复。正文和令牌不写入 URL、日志或浏览器持久缓存。助手回复遵循[消息渲染规则](chat-message-rendering-plan.md)。

## 资源限制与故障处理

实例的 SSE 订阅、恢复读取或手动压缩名额已满时返回 `429 SYSTEM_BUSY`。账号额度耗尽时返回 `429 TOO_MANY_REQUESTS`。两者均带 `Retry-After: 2`。已提交响应的 SSE 仍按断流恢复规则处理。

[应用默认值](../backend/src/main/resources/application-chat.yml)、[服务端常量](../backend/src/main/java/com/example/platform/chat/config/ChatSettings.java)和[客户端退避参数](../frontend/h5/src/constants/chat.ts)用于初始部署，实际容量需压测。

| 资源 | 约束 |
| --- | --- |
| 排队与执行 | 每实例 `chat.generation-slots` 默认 4 个生成槽，`chat.pending-slots` 默认与生成槽数相同，可单独指定。`chat.queue-seconds` 默认 30 秒，取正整数，任务排队截止时间和 Redis 生成名额有效期使用同一配置。整轮默认 120 秒，从认领起计，含准备时间。文字空闲默认 30 秒，有效推理活动可刷新空闲计时，心跳不能延长时限。 |
| 租约与回收 | 租约 30 秒，每 10 秒续租。回收间隔在启动时从 5～10 秒随机选取，每类最多扫描 100 条。 |
| 合批与快照 | 首段立即发送，后续按 100 ms 或 1 KiB 合批，按完整字符切分。快照间隔 2 秒，降级后仍按变化写入。 |
| Redis 回放 | 每流 512 条，写入后活跃期保留 600 秒，完成后 120 秒，其他终态 60 秒。阻塞读 3 秒，Redis 读超时须更长。 |
| SSE | 每实例默认 24 个订阅位，每个活跃订阅使用读写两个虚拟线程，读取期间独占并复用一条 Redis 连接。连接最长 150 秒，心跳间隔约 15 秒。每连接最多 128 帧或 256 KiB 估算队列，满载时最多等 3 秒且不超过连接期限，持续拥塞只断开该订阅。 |
| 恢复查询 | 每实例默认 4 个并发读位。重连退避 0.5～8 秒，轮询 2～8 秒，另加随机抖动。不得因集中降级无限加速快照或轮询。 |
| 账号额度 | 跨会话、设备和实例默认同时生成 2 个、订阅 5 条，每分钟最多 10 次新生成。滚动发布须计入额外实例的并发。 |

### 附件资源

| 配置 | 默认值 | 生效范围 |
| --- | ---: | --- |
| `chat.uploads-per-minute` | 30 | 每账号滚动 60 秒上传次数，跨实例共享 |
| `chat.upload-slots` | 4 | 每实例同时读取、校验并保存的上传数 |
| `chat.image-decoders` | 2 | 每实例并行解码图片数 |
| `chat.attachment-slots` | 2 | 每实例带附件的模型调用数，含文档上传解析，直到模型调用关闭 |

附件名额按请求计算，不限制单轮附件数量。上传处理繁忙返回 `429 SYSTEM_BUSY`。生成阶段在读附件前检查名额，满载时以 `INTERRUPTED / SYSTEM_BUSY` 结束，不请求模型。纯文字不占附件名额。

### 准入与额度释放

- 受理前检查[准入开关](../README.md#文本对话-api)并预留名额。开关关闭或 Redis 不可用时，新生成请求返回 503。每次外发前复查开关及当前账号下该任务的名额。名额丢失、过期或无法核实时，停止外发，仍在运行的生成任务记为 `INTERRUPTED / GENERATION_PAUSED`。
- 使用网关或供应商硬额度限制实际费用。应用幂等仅覆盖已持久化的操作，停止上游请求也可能计费。
- 原键重放先于队列检查。并发提交可能在检查后占满队列，已受理任务仍按 `EXECUTOR_REJECTED` 收尾。本实例取消排队任务后立即移出队列，其他实例取消时由原执行器出队后核对任务状态，不重复调用模型。
- 回滚或重复命中释放多余预留。投递拒绝、排队超时和排队中取消释放并发名额，保留频率计数。已认领任务在执行退出后释放。进程丢失时等待预留到期，期限为排队上限加生成时限再加 15 秒。
- 网关使用 TLS，限制请求体、频率和写超时。关闭 SSE 缓存和缓冲，核验 `X-Accel-Buffering: no`。监控连接回落、首段、终态、快照滞后、续租、连接池等待和[模型用量](chat-enhancements-implementation.md#文档超时与运行指标)。

### 故障与切换

应用不负责数据库或 Redis 的主从切换。单机部署验证服务中断、恢复和数据核对。已有副本且支持故障切换的环境还需演练切换与复制延迟。

| 故障 | 处理 |
| --- | --- |
| Redis 写流失败 | 有效生成者将已编号正文、序号与 `SNAPSHOT_ONLY` 一并提交到主库，继续生成并停止写流。提交不明先核对，失租即停。 |
| Redis 仅读取失败 | 不改变任务模式，退避查主库。恢复后只有 `STREAM` 可续接。集中降级时限制查询并发，保护续租、取消和收尾。 |
| Redis 淘汰或切换 | 丢流靠主库恢复。计数不可信时停止新调用，核对在途任务和额度后再开放。 |
| MySQL 中断或切换 | 暂停新增调用，恢复后核对占位、租约及上游请求记录。发生切换时还须隔离旧主、确认唯一可写主库并核对复制进度。不能排除已调用时不重派，查无记录也不直接补发。 |

数据库异步复制可能丢失已提交记录。上线前明确可接受的数据丢失范围（RPO）和恢复时间（RTO），演练备份恢复。数据库与 Redis 同时不可用时不得超过已确认的租约安全期限。

## 验证正常链路、重连与单实例故障

使用可控制首段、断流、延迟与计数的假模型。除并发受理外，默认 A 生成、B 订阅和取消。每次保存请求键、runId、上游请求次数、数据库终态及页面最终正文，逐项核对。

| 编号 | 操作与故障注入 | 必须观察到的结果 |
| --- | --- | --- |
| T01 | A、B 并发提交同一请求，丢弃首次响应后再次发送。 | 只建一个任务、一对消息，正常路径上游调用一次。改正文复用原键返回 409。 |
| T02 | 同一会话并发发送不同问题，再对旧任务重试。 | 同一时刻仅一个活跃任务。忙请求被拒绝。后续已有新轮次时不能重试旧问题。 |
| T03 | 暂停执行器超过配置的排队期限。分别模拟受理后崩溃与执行器拒绝。 | 过期任务不调用模型。未启动任务由回收器解占位，拒绝任务立即收尾。不能永久排队。 |
| T04 | 首个增量前刷新，断网换实例。把中文和 SSE 帧拆在不同网络块。 | 在历史与活跃任务读取间提交终态，两者仍须来自同一快照。恢复后无乱码、无重复、无二次模型调用。旧历史响应不覆盖新正文。 |
| T05 | 删除中间的“不是”，重复投递后续片段，再丢弃终态通知。 | 快照停在第 8 段，流从第 10 段开始时，等快照补齐第 9 段再续读。不得显示拼错的反义结果。只剩心跳也会查询主库，最后逐字一致。 |
| T06 | Redis 写入成功但响应超时，稍后恢复。另测仅读失败。 | 写侧只降级一次，活跃订阅返回 204，终结后订阅直接发 terminal。读侧故障不改任务模式。硬额度失效时拒绝新生成。 |
| T07 | 续租等锁直至过期。另测 A 宕机及旧结果迟到。 | 过期续租和旧写入均失败。失租只保留已提交前缀。旧任务不能清除新占位。 |
| T08 | 取消与完成并发，重复取消。再模拟模型超时或未知结果。 | 只有一个终态，取消返回实际状态。无自动重试，供应商结果不明时保留中断标记。 |
| T09 | 其他账户读历史、订阅、取消及重试。测试令牌过期和恶意 Markdown。 | 越权统一 404，无正文泄漏。到期断流。流式和历史展示均不执行脚本。 |
| T10 | 同一账号跨设备用慢页面和正常页面并发读取，反复断开重连并触发用户限额。 | 正常页面持续收流。慢页有界断开，连接和线程回落。超额请求不产生新模型调用。 |
| T11 | 中断后手动重试，再发送下一轮，记录模型输入。 | 保留原问题，只新增一个回复。下一轮上下文不包含未完成的回答或重复问题。 |

以模型请求计数和数据库结果为准。排队超时调用零次。刷新、重连与取消均不新增调用。

## 验证并发边界与基础设施故障

沿用上述双实例环境。把故障注入点放在实际写入与确认之间。除校验数据库行，还要记录浏览器最终正文、模型请求计数和资源回落情况。以下为验收标准，实际通过情况以对应环境的记录为准。

| 编号 | 复现步骤 | 通过条件 |
| --- | --- | --- |
| T12 | Redis 已到第 10 段，MySQL 只到第 8 段。由 B 取消，再丢弃一次终态通知。 | 通知用自动 ID 写入，不推进正文序号。各页面最终显示第 8 段前缀和取消状态。通知丢失或第 11 段迟到也不能改写终态。 |
| T13 | 让快照复制与第 11 段追加交错，保留未编号尾批，在持久层先提交第 11 段再送达第 10 段快照。 | 对每份快照逐字比较前 n 批拼接结果，正文与序号始终匹配。旧快照不能覆盖新版本。 |
| T14 | 分别在受理、认领、快照、完成和取消提交后丢弃数据库响应。 | 先核对主库。无重复任务、无二次模型调用，已完成任务不改为失败。认领不明不盲目启动。 |
| T15 | 模拟 length、max_tokens、上下文耗尽和未知结束信号。 | 分别得到对应错误码和中断提示。截断回复不进入下一轮上下文，不自动续写。 |
| T16 | 终态校正后，返回同一 run 先前的轮询、历史响应及旧连接增量。 | 状态、正文和序号均不被覆盖。换账号后无原账户内容残留。 |
| T17 | 高峰期停止 Redis，多个页面同时降级，再恢复 Redis。 | 轮询有抖动和并发上限，续租和取消可用。降级任务不反切，新任务按容量恢复。 |
| T18 | 触发 Redis 内存上限与键淘汰，单独移除排队任务名额。有副本时再演练切换。 | 丢流时不拼错正文。名额丢失的任务不调用模型。无法确认硬额度时拒绝新调用，存量请求核对后再恢复。 |
| T19 | 受理或认领后中断 MySQL 连接，恢复后用原键重试。换账号再订阅旧流。有副本时再演练切主和复制落后。 | 故障期间暂停新调用。核对已提交记录和上游请求，归属不明不补发。记录实际丢失范围与恢复耗时。新旧任务 ID 不复用，越权返回 404。 |

### 发布条件

1. 在隔离环境用真实 MySQL、Redis 和可控模型逐项核对 T01～T19，记录请求、最终正文、模型调用次数、失败步骤和复测结果。数据库切换和内存压力测试使用专用实例。
2. 通过真实网关与供应商验证首段延迟、结束信号、取消、实际调用次数与硬费用上限。测量正常和降级容量、慢连接、资源回落、恢复耗时和回退结果。
3. [自动联调](../README.md#双实例联调)仅覆盖部分场景。确认 19 项通过且容量与恢复指标满足预定目标后发布。各可选能力另按对应专题验收。
