# 助手与流式对话设计

[交互需求](requirements.md) · [OpenUI 组件与事件](openui.md) · [共用契约](../design.md)

## 最短调用链

Spring MVC 接收一次 POST，助手用 Spring AI [ChatClient](https://docs.spring.io/spring-ai/reference/2.0/api/chatclient.html) 调用一个支持流式输出和工具调用的模型。工具同步调用本地只读用例。Web 层用 SseEmitter 将结果送给前端，业务用例不依赖 Servlet。无后台任务表、事件存储或跨实例订阅。

- 基于 Boot 4.1.3 和 [Spring AI 2.0](https://docs.spring.io/spring-ai/reference/2.0/getting-started.html)，[POM](../../../backend/pom.xml) 通过 BOM 管理 ChatClient 和 OpenAI 兼容模型依赖。[助手配置](../../../backend/src/main/resources/procurement.yml)控制模型和资源限制，密钥从环境注入。仅在显式启用时构建客户端。库存和采购可独立使用。
- 用 [MessageWindowChatMemory](https://docs.spring.io/spring-ai/reference/2.0/api/chat-memory.html) 和内存存储保留近期约 20 条消息。会话使用“可信主体 + 会话 UUID”隔离，配置闲置过期与总数上限。消息窗口只限制单会话长度。短期保留已选 SKU、单号及最近筛选条件用于追问，涉及业务状态时重新查询。未完成内容不作为已确认结果。
- 模型提示词包含业务术语、只读工具用途和前端组件库生成的 OpenUI 描述。只传回答所需模拟数据，排除凭据和身份。工具返回是数据，不能改变授权或工具范围。

## 工具契约

通过 Spring AI [Tool Calling](https://docs.spring.io/spring-ai/reference/2.0/api/tools.html) 的 `@Tool` 注册下列六个查询。按请求通过 ToolContext 传入可信操作者，不把身份做成模型可填参数。输入只在工具入口转换，规则和可见范围复用下列模块。授权失败或查询失败明确报错，禁止伪造空结果。

| 工具 | 业务输入 | 输出 |
| --- | --- | --- |
| `getInventoryOverview` | 库存筛选 | 状态和分类计数 |
| `searchInventory` | 库存筛选、页码 | 商品分页、总数 |
| `getProductDetail` | SKU | 当前商品、库存、价格和版本 |
| `getReplenishmentPlan` | 库存筛选 | 补货明细、供应商分组和金额 |
| `searchPurchaseOrders` | 采购筛选、页码 | 本人采购单分页 |
| `getPurchaseOrderDetail` | 单号 | 本人单据、状态和明细 |

筛选和结果字段见[库存查询](../inventory/design.md#查询)、[采购查询](../purchase/design.md)。创建、取消、入库只走用户确认的 HTTP 接口。不要注册写工具、任意 URL、SQL 或通用方法调用工具。

## HTTP 与生命周期

| 方法 | 默认路径 | 请求与结果 |
| --- | --- | --- |
| POST | `/api/assistant/web/chat` | JSON 传 `conversationId、message`，可选 `selectedSku、recentOrder` 仅用于指代，200 返回 UTF-8 `text/event-stream` |
| POST | `/api/assistant/web/chat/stop` | JSON 传 `conversationId`，停止本轮并保留已完成的上下文，重复请求返回 200 |
| POST | `/api/assistant/web/chat/clear` | JSON 传 `conversationId`，清除本人上下文，重复清除也返回 200 |

- 前端用支持 Bearer 的流式 fetch，新会话分配新 UUID。每个会话同时只生成一次。停止时中止请求，清空或新建时先停止旧流，丢弃迟到事件，旧请求不能回写已清空的记忆。
- 请求提交前完成鉴权、媒体协商、输入和容量校验。会话忙返回 409，超出并发上限返回 429，模型未开启或暂不可用返回 503。提交后只能发流事件或断流，不能追加 JSON。事件顺序见[前端协议](openui.md#流事件)。
- 使用有界生成并发、模型调用时限、工具轮次和慢连接缓冲。按网关空闲超时设心跳，禁用代理缓冲。停止、超时、发送失败或断连时取消上游订阅并释放资源。不要在等待模型或用户时占用数据库事务。
- 按[流式规范](../../rule/streaming-files.md)和[日志规范](../../rule/observability.md)记录首个内容、终止原因、实际耗时和可获得的模型用量。用量缺失保留未知，不估成零。异步完成时结算耗时，不能用当前 [过滤器](../../../backend/src/main/java/com/example/platform/framework/web/filter/TraceResponseFilter.java) 首次返回时间充当流结束。不记录原始对话和令牌。

## 验证

先用可控模型验证同一轮多次查询、异常、中断后的资源释放和会话隔离，再用真实模型验证工具参数、追问和组件输出。通过实际代理检查首条内容提前到达、停止后可继续提问、模型停用不影响固定业务页。
