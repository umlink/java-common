# V1.3 对话服务防御性编程评审

评审基线：[feat/agent-streaming · `13140fd`](https://github.com/umlink/java-common/commit/13140fd4045906ee13964288b3e1b706010c42dd)。本文记录源码评审结论与后续验收项，不修改 [V1.3 业务契约](chat-v1.3.md)；文中建议尚未实施。

## 1. 区分前端协议错误与网络中断

[`followChatRun`](https://github.com/umlink/java-common/blob/13140fd4045906ee13964288b3e1b706010c42dd/web/h5/src/state/followChatRun.ts#L59-L93) 只对少数 HTTP 状态停止恢复。任务查询返回 `200` 但缺少必填字段，或返回另一个 `runId` 时，解码或校验会抛错，现有代码仍走退避重查。若错误持续，界面会留在恢复状态，重复查询也不能修复契约不一致。

建议只对网络中断、超时、限流和可恢复的服务错误退避；明确的读取协议错误应停止当前自动恢复，保留已显示的连续正文，并在现有状态区报错。正常切页产生的中止不提示错误。不新增局部重试入口。

发送和重新生成是写操作：收到无法解码的成功响应时，不能据此认定未提交。继续按 V1.3 复用原请求键核实，不换新键盲目重发。

**验收：** 分别返回缺字段的 `200`、错误 `runId`、暂时断网和 `429`。前两种停止自动恢复并保留正文；后两种按退避或 `Retry-After` 恢复读取，都不发起新的模型调用。

## 2. 只在提交结果不明时核对主库

[`ChatRunService.submit`](https://github.com/umlink/java-common/blob/13140fd4045906ee13964288b3e1b706010c42dd/src/main/java/com/example/platform/chat/service/ChatRunService.java#L59-L82) 对 `DataAccessException` 和 `TransactionException` 统一做原键复查。复查可以处理提交结果未知，但明确的事务回滚、SQL 配置错误等也会进入同一条路径，使故障归因变得困难。

建议区分明确未提交和提交结果不明。明确失败按项目错误契约处理，并保留 `traceId`、失败阶段和异常分类，不记录正文或凭证。提交结果不明确时仍须用原键查主库；无法确认时不重复投递。只在确认没有提交或本次预留未被采用时释放对应配额，不因核对失败而无条件释放。同请求键的并发冲突仍按原有幂等契约查重。

**验收：** 分别模拟确定性失败、已提交但确认响应丢失、核对期间主库不可访问。验证错误能定位，正常任务不被重复投递，配额不会提前释放。

## 3. SSE 状态探测避免读取整段正文

[`ChatStream.settled`](https://github.com/umlink/java-common/blob/13140fd4045906ee13964288b3e1b706010c42dd/src/main/java/com/example/platform/h5/stream/ChatStream.java#L199-L207) 按连接约每 3 秒核对是否终结或降级，使用的 [`ChatMapper.view`](https://github.com/umlink/java-common/blob/13140fd4045906ee13964288b3e1b706010c42dd/src/main/resources/mybatis/chat/ChatMapper.xml#L53-L58) 同时查询完整回复正文。周期探测用于补偿终态通知丢失，必要性明确；正文不参与判断，并发和长回复会放大额外读取。

先在压测中记录活跃连接、查询量和返回字节。若额外读取明显，仅给探测使用轻量查询，返回任务 ID、状态、投递模式和错误码，保留会话归属校验。`GET /runs/{id}` 仍是正文和快照序号的权威接口，不改探测周期，不另建缓存。

**验收：** 模拟终态通知丢失和 Redis 降级，确认客户端仍能以 HTTP 终态校正正文；比较变更前后探测返回字节和数据库开销。

## 执行顺序

优先处理第 1、2 项；第 3 项按压测结果决定。保留幂等键、租约和条件更新、会话归属校验、增量缺段检测及终态正文校正。这些检查分别保护不同的真实故障边界，不因减少分支而省略。
