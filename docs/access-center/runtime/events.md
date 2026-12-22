# 失效事件与审计

[写入事务](../database/permissions.md#transaction) · [时效](cache.md) · [外部通知](../integration/third-party.md#events)

## outbox_events

事件记录 eventId、type、作用域、目标引用、version、发生时间、投递状态、尝试次数和下次重试时间。通知携带最小引用，不携带个人明文、令牌和完整快照。按状态、重试时间索引。首期可使用数据库任务投递，无须引入独立消息系统。

<a id="scope"></a>

## 事件作用域

| 变化 | 消费动作 |
| --- | --- |
| USER_DISABLED / USER_SIGNED_OUT_ALL | 按 userId 失效所有会话，禁用同时阻止新登录，全设备退出允许重新认证 |
| GLOBAL_SESSION_REVOKED | 仅失效指定统一 sessionId 及其关联的客户端会话 |
| CLIENT_SESSION_REVOKED | 仅结束指定 clientId 的目标客户端会话，保留其他会话 |
| MEMBER_DISABLED / APP_ACCESS_BLOCKED | 分别按租户成员、租户成员与应用安装代次撤销对应访问，不跨租户 |
| CONNECTION_REVOKED | 停止指定租户接入实例的调用和投递 |
| 授权、组织或准入变更 | 按受影响的租户应用失效权限与可见范围，刷新对应工作区 |
| 展示名或头像变化 | 按[资料版本](../database/users.md#read-model)清理组合结果 |
| 第三方范围收缩 | 复查排队任务、未送达事件及重试范围 |

工作区本地退出不广播全局退出。撤销事件携带原主体和原会话或代次，只处理匹配项。[任务处置](../integration/backend.md#jobs)按执行主体区分。版本只在同一作用域内排序，出现缺口回查当前状态。缓存回填比较版本，重连主动核对。监控积压、失败及缺口，超限隔离并告警。

<a id="delivery"></a>

## 多实例投递与回执

- Admin 初期负责 Outbox。用短事务分别扫描到期任务和过期租约，按索引顺序小批量 [FOR UPDATE SKIP LOCKED](https://dev.mysql.com/doc/refman/8.4/en/innodb-locking-reads.html)。设为投递中，写领取者、数据库 UTC 毫秒时间计算的租约，递增尝试次数作为本次领取版本，提交后才调用下游。跳过锁只用于队列领取。
- 完成或失败均按事件、投递中状态、领取者、本次领取版本和未过期租约条件更新。零行表示已丧失处理权。失败按退避时间重排，超过重试上限隔离告警。超时未确认可在租约到期后重新领取，保留原 eventId。迁至 Worker 时先停原调度再接管积压。
- 至少一次投递，按事件 ID 和消费目标去重，成功后确认。互斥领取解决发送工作分配。若各 Runtime 实例有本地缓存，每个持有者都需独立失效，不能让多个实例竞争同一条通知后视为全部更新。
- 首期无跨请求缓存时直接读取权威状态。仅对允许短时一致的数据，启用本地缓存后可按请求核对权威版本，或使用广播加[到期兜底](cache.md#time)。新实例或重连先对齐当前版本。未证明全部约定目标完成时根据[传播状态](../database/releases.md#commit)记录，不凭发送成功声明全量生效。

## audit_logs 与 authorization_decision_logs

授权变更审计记录实际操作者、委托主体、租户、应用、目标、原因、脱敏前后差异、结果、时间、traceId 和版本。失败或拒绝事件独立留痕，避免被业务回滚吞掉。鉴权诊断按 decisionId 关联业务请求、命中来源和拒绝原因。高频成功判断按需采样，不能采样丢弃授权变更。审计员仅在获批范围只读检索，限制保留期和导出。
