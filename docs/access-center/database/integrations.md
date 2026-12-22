# 第三方接入表

对应[第三方接入设计](../integration/third-party.md)。按启用场景建表。复用应用、客户端、服务账号、审计和 Outbox。除全局应用外，以下关联均以 tenant_id 和 connection_id 联合校验租户归属。

| 表 | 关键字段与约束 |
| --- | --- |
| integration_connections | id、tenant_id、app_id、installation_id、client_id、kind、status、expires_at、grant_version、credential_ref。租户与应用开通记录关联，按客户端与接入方向区分实例，凭据仅存引用 |
| integration_grants | connection_id、mode、scope、主体引用、字段白名单、人员范围、有效期及撤销时间。区分租户批准、服务授权与用户委托。上游管理的委托仅保存引用 |
| integration_member_refs | connection_id、member_id、member_ref。在同一租户接入内成员与外部引用一一对应，撤销或离开后不得转给其他成员 |
| directory_mappings | connection_id、object_type、external_id、目标本地 ID、任职代次、source_version、有效期。以 ended_at 生成[当前标记](conventions.md#current)，同一连接、对象类型、外部 ID 和标记联合唯一，历史保留 |
| directory_sync_runs | connection_id、run_id、同步模式、起止游标、状态、计数与脱敏错误。按连接串行推进，重试不跳过失败项 |
| webhook_subscriptions、webhook_deliveries | 订阅绑定连接、事件类型、已验证地址和密钥引用。投递按 (subscription_id, event_id) 唯一，记录尝试次数、状态及下次重试时间 |
