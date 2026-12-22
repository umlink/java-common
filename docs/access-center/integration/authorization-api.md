# 统一授权决策契约

[计算规则](../03-authorization.md#decision) · [业务执行](backend.md) · [一致性](../runtime/cache.md)

以下为内部接口设计，路径相对 `/api/v1`。用户和应用由[已验证的调用上下文](authentication.md)确定，tenantId 是待校验的目标。见[通用契约](../engineering/api-conventions.md)。

| 接口 | 职责 |
| --- | --- |
| GET /me、/me/tenants、/me/applications | 当前身份、候选租户、获准应用 |
| GET /me/access | 工作区快照绑定 memberId、appCode、installationId、tenantId 和客户端，返回 permissions、version 及[时效字段](../runtime/cache.md#time)，仅供展示 |
| POST /authz/evaluate | 一次返回关联的操作、行范围与字段约束 |
| POST /authz/check、/authz/batch-check | 简化布尔判断，仅用于无附加约束或已验证目标的操作，批量按 itemId 返回 |
| GET /admin/roles | 查询管理范围内的角色 |
| POST /admin/grants | 写授权，携带预期版本和幂等键 |
| GET /admin/access-sources | 限诊断管理员，按租户、应用、成员和操作返回当前有效来源、范围、期限及拒绝原因 |

## POST /api/v1/authz/evaluate

例：业务端预先规定导出同时需要 read 与 export，不能由前端选择省略检查。操作组按 ALL 判定，服务端在同一授权版本下计算全部结果。单操作传一项。

```json
{"tenantId":"tenant-a","resourceType":"order","allOf":["order.read","order.export"]}
```

```json
{
  "code": "OK",
  "message": "成功",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4730",
  "data": {
    "allowed": true,
    "decisionId": "dec-101",
    "version": "128",
    "evaluatedAt": "2026-12-22T09:50:00Z",
    "nextChangeAt": "2026-12-22T10:00:00Z",
    "cacheable": false,
    "operations": [
      {"code":"order.read","rules":[
        {"scope":{"type":"ALL"},"fields":{"phone":{"read":"MASKED","write":"DENY"}}},
        {"scope":{"type":"DEPARTMENT_IDS","values":["d10"]},"fields":{"phone":{"read":"READ","write":"DENY"}}}
      ]},
      {"code":"order.export","rules":[
        {"scope":{"type":"DEPARTMENT_IDS","values":["d10"]},"fields":{"phone":{"read":"READ","write":"DENY"}}}
      ]}
    ]
  }
}
```

例中同一成员单独查看时 d10 明文、其他部门脱敏，导出只含 d10。allowed 仅表示通过操作门槛。规则按[逐行合并语义](../03-authorization.md#decision)执行。cacheable=false 的结果不跨请求使用。可缓存结果含 expiresAt，拒绝也标明已知的下次变化时间。

<a id="fields"></a>

## 字段读写

- fields 以资源契约内的稳定字段路径为键，如 contact.phone、items[].price。路径由服务端 Schema 解析，逐个检查数组元素，父对象权限不自动放开子字段。未知输入拒绝，未知输出不自动公开。
- 已明确声明为普通字段的内容按业务契约处理。受控字段缺规则时读取 HIDDEN、写入 DENY，两个维度分别计算。只写允许 HIDDEN + WRITE，返回值与日志均不回显。
- 创建与更新分别取对应操作的规则。局部更新只处理提交的字段。替换请求不能因字段未显示而清空不可写值。提交禁止字段或脱敏占位值时拒绝并指明需重新填写，服务端不得把占位文本当真实值。敏感字段变更采用显式替换动作，不靠字符串猜测。批量写逐对象检查。

## 结果与错误

启用数据范围后先支持内置类型。部门树在服务端解析为 DEPARTMENT_IDS，成员范围为 MEMBER_IDS，SELF 绑定当前 memberId，另支持 ALL 和 NONE。业务后端将范围映射为受控查询条件，具体对象的归属和状态由业务库验证。未返回所需操作、版本不一致、规则缺失或无法解释时拒绝。命中可缓存的普通判定必须返回 expiresAt。

不单独发布可被误拼接的行权限和字段权限接口。若适配既有接口，必须从同一份决策派生。授权来源只向诊断管理员返回。

单项判定只有 HTTP 调用成功、`code=OK`、`data.allowed=true` 且所需规则完整时才进入业务约束检查。`data.allowed=false` 返回 200，业务端拒绝该操作并保留 decisionId。批量按 itemId 逐项核对 data 中的结果，缺失或重复的项不放行。调用失败见[HTTP 状态](../engineering/api-conventions.md#errors)，超时或无法判定执行[故障策略](../runtime/cache.md)。
