# V1.3 H5 对话技术实施方案

以 [V1.3 技术方案](chat-v1.3.md)为契约；字段按 Spring Boot H5 Controller 和已验证的后端工作副本核对。H5 包含登录、会话和 V1.3 对话；管理员通过后端开通账号，不开放注册，详见 [H5 用户与登录](h5-user-auth.md)。本文件不改变后端状态机、接口或数据库设计。UI 规则见 [H5 设计](../web/h5/design.md)，工程约束见[通用开发规范](../web/AGENTS.md)与 [H5 专项规范](../web/h5/AGENTS.md)。

## 范围、目录与上线边界

[H5 对话消息渲染技术方案](chat-message-rendering-plan.md)已定稿，待实施。组件选型、流式状态、图片、复制和回复时间的验收以该方案为准。下方仍记录现行接口，消息历史尚未返回 `finishedAt`。

- 用户端在 `web/h5/`，采用 React、TypeScript、Vite、Tailwind CSS 和 shadcn/ui。消息区、输入区和移动侧栏用官方组件组合；不接 AI SDK 聊天传输、不新增 Node 生产服务。管理端不在本期范围。
- `pages/ChatPage.tsx` 处理页面组装和选中会话；`components/chat/` 内的会话列表、消息区、输入区只接收数据和回调。复用 `Message Scroller`、`Message`、`Bubble`、`Input Group`、`Sheet`，按实际需要引入。通用值按业务进入 `constants/chat.ts`，类型进入 `types/chat.ts`。
- `api/chat.ts` 只处理 JSON 请求与结果；`api/chatStream.ts` 只做受控 Fetch 和解帧。会话／历史由 `useChatSessions` 负责；`useChatRun` 执行生成、取消、订阅和恢复；`chatRunReducer` 只计算状态。后者单测不依赖 React、网络或真实计时器。
- 开发使用 Vite 同源代理；生产保留 `/chat/` 页面和默认 `/api/chat/h5/**` API。发布构建将 `web/h5/dist/` 纳入 JAR 的 `static/chat/`，独立配置静态入口，仅匹配 H5 页面请求，不改变 API 错误与鉴权。Maven 使用独立的 `h5-web` profile 打包，不改变默认后端构建。

## 接口对照

以下均相对默认 API 根路径 `/api/chat/h5`。JSON 按实际 HTTP 状态和 `ApiResponse.code` 判断，`data` 承载业务字段；问题定位使用 `traceId`，不展示堆栈或凭证。SSE 的 `200` 与空正文 `204` 单独处理。

| 请求 | 前端使用方式 |
| --- | --- |
| `GET /sessions` | 返回 `sessions`、`nextBeforeUpdatedAt`、`nextBeforeId`。后两项成对传回 `beforeUpdatedAt`、`beforeId`，用原值，不重新格式化或自行推算。刷新首页与已加载区间重叠时保留原分页进度。若另一端新增会话占满首页且两段不相连，从新首页的游标继续加载，保留选中项与较早记录。 |
| `POST /sessions/start` | 点「新建会话」先打开本地草稿。发送首条消息时提交 `text` 和 `clientRequestId`，收到 `202` 或同键重放的 `200` 后才切换到服务端会话。结果未确认时保留草稿，用原文和原键重试。详见 [README 对话接口](../README.md#文本对话-api)。 |
| `POST /sessions/{id}/rename`、`POST /sessions/{id}/delete` | 侧栏菜单可改名或确认删除。仅逻辑删除，保留原文及已绑定的附件。活动任务结束后才可删除。 |
| `GET /sessions/{id}/context` | 已保存会话在文字模式打开工具栏用量面板时读取。展示当前模型下的历史估算，区分全部纳入、容量裁剪、最近一轮过长和达到扫描上限。上次用量未上报的字段显示「—」。 |
| `GET /sessions/{id}/messages` | `size`、`beforeMessageSeq`；结果含 `messages`、`nextBeforeMessageSeq`、`activeRun`。向上翻页使用服务端游标；旧历史页不得覆盖当前任务进度。 |
| `POST /sessions/{id}/compact`、`GET /sessions/{id}/context?jobId=…` | [上下文压缩](chat-context-compaction-plan.md#5-h5-与-http-契约)启用后，在详情面板确认发送内容和接收方。仅在面板打开、任务执行中查询状态，结束后重新读取一次覆盖统计。 |
| `POST /sessions/{id}/runs` | `text` 和 `clientRequestId`；`202` 首次受理、`200` 幂等命中。使用返回的 `runId`、`status`、`userMessageId`、`assistantMessageId`。 |
| `GET /runs/{id}` | 取得同一版本的 `text`、`snapshotSeq`、`deliveryMode`、`status` 和 `errorCode`。作为快照恢复与终态校正依据。 |
| `GET /runs/{id}/events` | Fetch 发送 Bearer 和 `Accept: text/event-stream`；续读用已应用的十进制 `Last-Event-ID`。 |
| `POST /runs/{id}/cancel` | 停止生成，按返回的实际状态处理；请求结果不明先查任务。取消不承诺清除已保存的正文。 |
| `POST /runs/{id}/regenerate` | 仅用户主动对有资格的最新一轮终态点击时发送新 `clientRequestId`。复用服务端返回的原用户消息 ID，不复制原问题。 |
| `POST /runs/{id}/continue` | 最新文字回复达到输出上限且已有正文时，在正文下提供「继续生成」。新键发起，未确认用原键重试。先取新任务快照，随后仅追加新片段。 |

发送中或操作结果未确认时，新建、切换会话和退出登录前先确认离开，浏览器支持时也提示刷新风险。放弃离开后保留原参数和请求键，确认离开不取消已受理任务。请求正文和凭据不写入持久缓存。刷新后读取历史中的 `errorCode` 恢复失败原因，旧响应缺少此字段时按状态兜底。

`409 SESSION_BUSY` 复查当前会话任务，不新建任务；`KEY_CONFLICT` 不静默变更键；`RETRY_NOT_ALLOWED` 刷新当前状态。`429` 尊重 `Retry-After`，不自动补发模型请求；`401` 只有现有凭证流程支持时刷新一次；`404` 不暗示是否属于其他账号。默认不把接口失败做成局部重试按钮。

## 发送与恢复状态

1. **确定显示对象。** 会话切换时用账号、会话和请求代次确定响应归属。发送一次生成一个请求键，结果未知时保留原文和原键。收到受理结果时按服务端 ID 对齐用户与助手消息；如果是回放到已进行的任务，先查询快照，不能用空文本配裸序号。
2. **打开或刷新会话。** 历史返回 `activeRun` 后，查任务正文快照，与序号原子采用，再开始订阅。没有活跃任务就展示历史。写入受理、生成结束及页面恢复时刷新会话列表首屏，合并已加载的较早会话并保留当前选中项。
3. **应用事件。** 按 UTF-8 流式解码、按 SSE 帧组包，支持 CR、LF、CRLF、多行 `data`。校验 `runId` 和序号：旧段丢弃，下一连续段追加，跳号立即停流并补快照。快照暂未覆盖缺段时保留连续前缀，按退避查状态，不跳过缺字。
4. **降级与终态。** 活跃任务 `204` 或读到 `SNAPSHOT_ONLY` 时转 HTTP 轮询，同一任务不反切。收到 `terminal` 立即调用任务查询，按主库结果校正，不读取通知的物理 Redis ID；EOF、静默和心跳触发核对，不显示完成。最终正文整体替换，即使更短；之后丢弃本任务的迟到帧和旧查询。
5. **约束资源。** 当前页面只有一个有效订阅和一个在途恢复查询。切页、切账号、前后台恢复时清理并核对，不增加新的模型调用。按 V1.3 配置重连退避和抖动；渲染可在一帧内合并多段文本，不改变连续序号处理。历史分页与增量不能触发重复滚动。

### 界面只保留必要反馈

不加需求未定义的小字说明、辅助标签或脚注；局部请求失败统一进入现有页面／会话状态，不在列表行、气泡、卡片旁新增「重试」。**AI 对话保留显式重试**：发送结果不明时「重试发送」复用旧键；终态可重试时「重新生成」用新键；断线续读和 HTTP 快照恢复由程序按协议执行，不等于重新生成。

## 实施与验收顺序

| 阶段 | 实施 | 验收 |
| --- | --- | --- |
| 0. 工程骨架 | Vite 入口、主题、shadcn 配置、锁文件、类型检查和 lint。 | 干净安装，开发入口和生产预览可打开，生成资源使用 `/chat/` 基址。 |
| 1. 会话和鉴权 | 管理员创建账号，浏览器用内置登录拿到 Bearer，完成会话、历史分页和当前任务恢复。 | JWT 过期行为按既有流程，越权无数据泄漏，换账号清除旧正文，历史游标正确。 |
| 2. 发送和流状态 | 先验证解帧和 reducer，再接发送、停止、手动重新生成、缺段和轮询。 | 中文跨网络块、重复片段不重拼、缺段不反义、`204` 不重连、取消后正文缩短、弱网恢复不产生第二次模型请求。 |
| 3. H5 与单 JAR 联调 | 两个 Spring Boot 实例经实际入口接同一 MySQL、Redis 和可控假模型，核查打包、代理与真机交互。 | 手动换实例、切前后台和回退恢复；真实 iOS Safari、Android Chrome 验软键盘和触屏；验证静态入口、API 真正的 404、首段不被代理缓冲。 |

用户端 JWT 由内置 H5 登录会话签发，刷新与退出遵循认证接口。管理端建号继续使用原有外部 JWT 验证和独立 `user.write` scope。未定义交互按需求确认，不根据组件演示扩写。完整上线仍需满足 [V1.3 发布条件](chat-v1.3.md#发布条件)。

## 长会话滚动采样

在 [H5 浏览器冒烟](../src/test/scripts/h5_stream_display.mjs)中设置 `CHAT_TEST_SCROLL=1`，固定 80 条 Markdown 消息，每条含 5 行列表和行内代码，其中 16 条带文本附件记录。每页 20 条，在 390 和 1024 像素宽、844 像素高的 Chromium 视口中逐页加载。每次插入历史后比较原首条消息的纵坐标。从顶部连续 180 帧按比例设置滚动位置，每 10 帧采样一次挂载 Markdown 的行数。

2026-12-12 本机无头 Chromium 单次采样，两档视口共 6 次前插，偏移均为 0 px。两档各 180 个帧间隔，p95 为 16.7 ms，最大 16.8 ms，超过 25 ms 的间隔和 Long Tasks 均为 0，采样挂载峰值均为 47 行，结束距底部 0 px。此处保留 80 个定位容器，统计内容子树挂载数。帧间隔只作观察，未测真机触摸惯性、图片解码及软键盘。
