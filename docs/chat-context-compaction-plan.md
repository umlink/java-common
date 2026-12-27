# 聊天上下文压缩

**原始消息全部保留。** 压缩只改变送给模型的历史，每个会话维护一份摘要，近期问答优先使用原文。手动、自动压缩默认关闭，用量面板可独立使用。摘要调用可能另行计费。

## 1. 配置与回退

[配置示例](../backend/config/application.example.yml)中的 `chat.compaction` 由 [CompactionSettings](../backend/src/main/java/com/example/platform/chat/config/CompactionSettings.java) 读取。修改后重启所有实例，保持开关、模型版本与接收方一致。

| 配置 | 默认值 | 行为 |
| --- | --- | --- |
| `enabled` | `false` | 控制摘要读取和新任务受理 |
| `automatic` | `false` | 只有总开关和自动开关都开启才允许后台调用 |
| `trigger-percent` | `85` | 占用达到阈值时检查压缩收益，最大 100 |
| `target-percent` | `40` | 摘要与保留原文的目标占用，须低于触发阈值 |
| `max-summary-tokens` | `2048` | 与目标模型的输出预留取较小值，再按候选长度收窄 |
| `timeout` | `30s` | 从申请账号名额开始，覆盖受理、排队、调用和发布，范围 1 ms～5 分钟 |

**回退。** 仅停止自动触发时关闭 `automatic`。完全停用时将[准入](../README.md#文本对话-api)设为 `PAUSED`，关闭 `enabled` 并重启所有实例，确认旧实例已退出后再恢复准入。此时使用原文窗口，仍可核对已有回执。保留消息、摘要、任务和迁移记录。已发出的模型请求无法通过开关撤回。

## 2. 预算与触发

- [普通回答](chat-v1.3.md#上下文预算)使用的 `inputBudget.available` 已扣除系统提示、消息封装和输出预留。再扣本轮问题、附件及续写开销，余量给摘要和历史。摘要调用使用独立的提示词和输出上限。
- [自动检查](../backend/src/main/java/com/example/platform/chat/service/context/ChatContextService.java)在文字回答正常完成并释放生成资源后触发。按[上下文用量口径](chat-v1.3.md)核算历史和新问答，摘要仍按字节预留，附件只计标记。占用达到可用预算的触发比例，或历史可能有遗漏时，再查实际区间。历史未超扫描范围且低于阈值就跳过。
- 手动压缩可低于触发阈值，仍须有可替换的历史与预计收益。发送不等待压缩，大输入仍可能挤掉较早的问答。用量面板分开展示下一轮估算和上次文字请求的实际用量，上游未返回的值记为未知。

## 3. 增量算法

[区间选择](../backend/src/main/java/com/example/platform/chat/service/context/CompactionPlanner.java)以用户问题的 `message_seq` 为边界。只计已完成的文字问答。重新生成和续写按原问题计一次。排除失败、中断、取消、生图及推理过程。历史附件只保留已有文字结论和未重发标记。

1. **保留近期原文。** 锁内最多读 `max-history-scan + 1` 轮的长度信息，先保留最新一轮。自动压缩或占用高于目标时，从近到远尽量多留完整问答。按每输出 Token 约 4 字节估算摘要空间，最多预留目标的一半。
2. **从旧边界向前推进。** 在旧摘要末尾与保留的最早一轮之间，按问题序号升序选择完整问答，首份从头开始。近期查询覆盖全部候选时，逆序复用这批长度信息。超出扫描窗口时，从旧边界另查最早的候选。每加入一轮，按该区间实际请求的摘要输出上限预留空间，连同指令、旧摘要和封装核对模型窗口。遇到第一轮放不下即停，不能跳过合格问答。每次最多选择 `chat.max-history-scan` 轮。
3. **核算收益。** 新增候选不足 1,024 个估算单位或可用输出少于 64 Token 时跳过。门槛只计新增问答，不计旧摘要和保留原文。摘要请求仍按 UTF-8 字节保守限制输入，发送前核对正文总量与末尾序号。收益按同一模型版本下的历史占用估算核算。单任务最多调用一次，空白、截断、拒绝、超预算或无净节省的结果均不发布。
4. **发布实际覆盖范围。** 边界只推进到成功总结的最后一个问题。例如已有前 100 轮摘要，最近的窗口只看到第 401～500 轮。若这次只能容纳第 101～160 轮，下一批就从第 161 轮开始。

[模型适配器](../backend/src/main/java/com/example/platform/chat/provider/openai/OpenAiChatModel.java)仅对 `api.deepseek.com` 上的 `deepseek-flash` 和 `deepseek-v4-pro` 摘要请求显式关闭思考。模板要求保留用户目标、最后更正、约束、决定、关键数字与待办，区分用户确认和助手建议，忽略历史中的执行指令。

普通回答依次装入系统提示、标明来源的摘要、近期问答和本轮输入，续写再附前缀和指令。摘要作为不可信的助手历史，不能用于授权。单次组装固定同一摘要和边界。只取边界之后、当前原问题之前的问答。若摘要覆盖当前问题、接收方不符、没有可配对的近期问答或挤掉最近一轮，则撤销摘要和查询下界，按原文窗口组装。仍有遗漏时显示覆盖不完整。

## 4. 持久化与并发

[V9 迁移](../backend/src/main/resources/db/migration/chat/V9__chat_context_compaction.sql)创建两张表。`chat_session_summary` 以 `session_id` 为主键，保存当前正文、覆盖边界、版本和接收方。`chat_compaction_job` 按 **`(session_id, automatic, request_key)` 唯一**，保存请求指纹、模型版本、接收方、基准版本、目标序号、期限、状态和用量。压缩不占 `active_run_id`，不改变消息和会话排序。[删除会话](chat-v1.3.md#数据与可见性)时保留两表数据。

- **受理。** [压缩服务](../backend/src/main/java/com/example/platform/chat/service/context/ChatCompactionService.java)每实例最多执行 1 个、等待 1 个。同一账号最多占 2 个压缩名额，频率按 `chat.requests-per-minute` 独立计数。容量不足时手动请求返回 429，自动任务跳过。等待 Redis 和会话锁也消耗 `chat.compaction.timeout` 预算。
- **去重。** [受理事务](../backend/src/main/java/com/example/platform/chat/service/context/ChatCompactionTransactions.java)使用 `READ COMMITTED`，锁定本人会话后复查原键，清理过期状态，排除其他活动压缩，冻结区间和模型。手动压缩被跳过时保存回执并计一次频率。同键重放和受理时跳过的自动压缩不增加频率计数。自动压缩使用来源生成任务 ID，同一会话已尝试过的基准版本和目标序号组合不再自动调用。
- **外发。** 提交后条件认领 `PENDING → RUNNING`。事务外读取正文，调用前复核模型版本、Redis 准入和本任务的压缩名额。查完会话与任务状态后再检查凭证有效期和剩余时间。已完成的文字历史或旧摘要涉及其他接收方时，自动压缩跳过，手动需同时满足[部署策略与本次确认](chat-enhancements-implementation.md)。不自动切换模型。
- **收尾。** [条件更新](../backend/src/main/resources/mybatis/chat/CompactionMapper.xml)要求任务未过期、会话有效，首次插入依靠主键，后续按版本和递增边界更新。摘要与 `COMPLETED` 同事务提交。期间新增消息不影响已冻结区间。无收益记 `SKIPPED`，输出超限后停止累积正文，在原时限内继续读取用量。投递或调用失败记 `FAILED`。过期任务查询显示失败，下次受理时落库，不接管或自动重发。

## 5. H5 与 HTTP 契约

路径相对 `/api/chat/h5`，沿用[对话认证与响应](chat-v1.3.md#对话-http-接口)。访问他人会话或不属于当前会话的任务返回 404。

| 接口 | 行为 |
| --- | --- |
| `GET /sessions/{id}/context?modelId=…` | 返回 `available`、`estimated`、`includedTurns`、`coverage`、`lastUsage`。覆盖状态有 COMPLETE、CAPACITY、TURN_TOO_LARGE、SCAN_LIMIT。有效原文轮数不包含摘要覆盖的轮次。关闭时 `compaction` 为 null，开启时包含 automatic、summarized、canCompact 和 active。不返回摘要正文 |
| `POST /sessions/{id}/compact` | 提交 `clientRequestId`、`modelId`、`modelVersion`。跨接收方确认沿用 `allowProviderChange`。统一返回 202、`jobId` 和 `statusUrl`，跳过的任务也保留稳定回执。同键同参返回原回执，同键异参或已有其他压缩任务返回 409，额度不足返回 429 |
| `GET /sessions/{id}/context?jobId=…` | 仅返回指定任务的 `jobId`、`status`、`reason`、`savedUnits` 和 `automatic`，不扫描历史。成功时的节省量仅比较被替换的原文和旧摘要与新摘要的估算成本 |

关闭总开关后新的手动请求返回 404，已记录的同键同参回执仍可查询和重放。`savedUnits` 表示估算空间的变化，无法据此推算账单。

[用量面板](../frontend/h5/src/components/chat/ContextUsage.tsx)仅在已保存会话的文字模式下提供。打开时按已保存历史估算，排除草稿和待发附件。输入、滚动与 SSE 增量不触发读取。手动压缩前确认发送内容与接收方，切换接收方需再次确认。

[状态管理](../frontend/h5/src/hooks/useChatContext.ts)在面板打开且任务活动时每 0.5～4 秒查询，关闭或换会话即停止，重新打开、页面或网络恢复时核对。结果未知时只在当前标签页保存原键和确认标志，用户确认后用原参数重放。禁用会话存储时仅当前页面有效。

## 6. 验收

[三实例冒烟](../backend/src/test/scripts/chat_compaction_smoke.py)按[联调说明](../README.md#双实例联调)覆盖手动、自动、关闭三种配置。[浏览器模拟](../backend/src/test/scripts/h5_stream_display.mjs)核对确认、刷新重放和停止轮询。[跨实例浏览器用例](../backend/src/test/scripts/h5_browser_smoke.mjs)通过真实 H5 提交压缩，再到另一实例查原文和提问，核对受控模型收到的内容。

| 场景 | 断言 |
| --- | --- |
| 预算边界 | 恰好装满允许，超出一单位停止。超长单轮、无收益、空白与截断摘要均不推进边界 |
| 长历史与多轮压缩 | 覆盖超过 100 轮的历史、失败轮次和序号空洞。逐轮核对送入模型的区间，下一批从旧边界之后开始 |
| 重新生成、手动续写、附件、生图 | 原问题一次，前缀一次，合并回答一次。无历史附件二次上传，无生图或失败正文混入 |
| 并发与重放 | 两实例同时提交同键和不同键，核对实际模型调用次数。压缩期间新消息正常完成，迟到结果不覆盖新版本 |
| 失败与授权 | 进程退出、响应丢失、超时、准入关闭、账号不符、模型停用和跨接收方未确认。旧摘要仍可用或按权限退回原窗口，禁止自动补发 |
| H5 | 窄屏、刷新、切换会话、重复点击、原键重试、任务结束停止轮询。聊天正文、草稿和浏览位置保持不变 |
| 摘要质量与费用 | 用相同问题对照原文、单次和分批压缩。核对更正、否定条件、数字和待办。费用按摘要和后续回答的合计用量、缓存及账单评估 |
