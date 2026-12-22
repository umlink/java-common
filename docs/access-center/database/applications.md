# 应用、客户端与资源

[准入规则](../03-authorization.md#entry) · [资源发布](../integration/backend.md)

## applications 与 tenant_applications

applications 保存唯一 code、名称、类型、owner、环境和状态。应用全局停用阻断全部租户。负责人计划离开前移交，强制离职先撤权再由平台接管。

<a id="install"></a>

tenant_applications 每代一行，(tenant_id, app_id, installation_id) 唯一并供外键引用。以 uninstalled_at 生成[当前标记](conventions.md#current)，(tenant_id, app_id, current_mark) 唯一。保存状态、起止时间、准入和功能限制模式。首次开通生成代次，暂停和到期阻断访问，续期或解除暂停仍是同一代，重验资格。正式卸载写入 uninstalled_at，同事务终止该代分配、委托、任务、服务授权及订阅，失效上下文、缓存和未提交计划，保留历史。重新安装生成新代次，默认无成员授权，旧配置只可预览后显式采用。租户应用的授权关系与任务须能定位所属代次，旧代记录不得通过相同 app_id 重新命中。

## application_members

仅在指定分配、限期或单独限制时建立，当前代内按 (tenant_id, app_id, installation_id, member_id) 唯一。assigned、assigned_from、assigned_until 记录分配，blocked、blocked_from、blocked_until 记录单独暂停。两个时间窗独立，暂停期间可撤销分配。解除限制只重算[准入](../03-authorization.md#entry)，不恢复旧分配。多来源按[限制规则](tenants.md#holds)处理。套餐白名单启用后才建 application_entitlements，按当前代和权限唯一，带有效期。

## application_clients、api_resources 与 service_accounts

- application_clients 绑定 app_id、签发方、外部 client_id、客户端类型、回调白名单、认证方式与状态。(issuer, client_id) 唯一。后台、消费者端和机器任务使用不同客户端。
- api_resources 记录所属应用、签发方、目标 audience 与状态。共享服务只登记一次。client_api_grants 绑定来源应用的客户端、目标 API 和允许的 scope，默认拒绝。共享 API 的所有者与调用方分开校验，见[跨服务执行](../integration/backend.md#shared)。
- service_accounts 记录应用、机密客户端引用、用途、负责人、状态和到期时间。每个目标租户明确授予服务能力和范围，停用负责人时复核归属。资源发布凭据与运行时凭据分离，不保存明文密钥。

## resources 与 permissions

permissions 按 (app_id, code) 唯一，保留名称、资源类型、风险、状态、废弃时间与替代编码。已发布编码的业务动作及对象语义不可替换。可选 resources 按 (app_id, type, code) 唯一，父级同应用且无环。resource_permissions 以资源和权限 ID 绑定，双方必须同应用。路由、菜单统一使用路由编码，展示目录不参与授予。

项目注册与跨环境发布共用[版本、同步记录和逐项基线](releases.md)。资源目录回退不能恢复旧角色授权。
