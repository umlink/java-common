# 资源同步与发布包契约

[项目清单](backend.md) · [发布规则](../runtime/config-release.md) · [存储](../database/releases.md) · [测试](../delivery/acceptance.md#release)

## 共用入口

内部前缀 `/api/v1/integration/resources`。原项目清单和跨环境包分别解析为同一批类型化变更，复用校验、差异、提交和历史。清单只能维护声明资源。生产侧两种输入均执行相同的环境、版本和授权检查，不能改用普通 sync 跳过预览。以下为设计契约，尚未发布。

| 方法与相对路径 | 输入与结果 |
| --- | --- |
| POST export | 来源端按应用、作用域、选项从一致快照生成包及可信来源证明。导出后内容不可改 |
| POST validate | 解析清单或包，校验结构、方向、编码、引用、支持版本及禁传字段，返回定位到项的错误，无业务写入 |
| POST preview | 清单、包、rollbackOf 或 reapplyOf 四选一，附目标、选择项、映射及决议。返回 planId、摘要、预期版本、过期时间、阻断项、影响及需确认项 |
| POST sync | 发送 planId、摘要、预期版本和确认项，携带 Idempotency-Key。服务端重算并校验操作者，只执行绑定计划，不接受替换载荷。返回 recordId 及提交状态 |
| GET versions、GET versions/{recordId} | 按目标应用与授权范围查询历史、执行差异和传播状态。可用幂等键查询不确定结果 |

来源环境由可信签发配置识别，目标环境从部署上下文读取。离线导入先验证受信来源证明与内容摘要的绑定，仅自报来源或摘要不可信。限制文件大小、项数和嵌套深度，拒绝未知字段、重复键、非法引用与可执行内容。示例仅展示载荷，不含分离的来源证明。

## JSON v1

以下为导出文件内容，摘要和来源证明绑定该包，HTTP 响应包装及追踪号不进入文件。示例为阶段 2 已支持数据范围的租户包。阶段 1 仅发布无需行级约束的操作，不携带 dataScope。APP 包的权限定义沿用[资源清单](backend.md)的 code 和 name，增加 type 与 action。

```json
{
  "schemaVersion": 1,
  "releaseNo": "REL-003",
  "sourceEnvironment": "sit",
  "appCode": "orders",
  "scope": "TENANT",
  "sourceTenantRef": "demo-company",
  "sourceInstallationRef": "demo-company-orders-r2",
  "sourceVersion": 38,
  "baseVersion": 35,
  "createdAt": "2026-12-22T09:00:00Z",
  "requires": [{"type":"permission","code":"order.export","contractVersion":1},{"type":"permission","code":"order.read","contractVersion":1}],
  "items": [
    {"type":"role","code":"operator","action":"UPSERT","name":"运营人员"},
    {"type":"rolePermission","code":"operator-export","action":"UPSERT",
     "roleCode":"operator","permissionCode":"order.export","dataScope":"SELF"}
  ]
}
```

- 仅 TENANT 包必填 sourceTenantRef 和 sourceInstallationRef，缺失则拒绝。后者为来源租户下该应用的安装逻辑引用，同代稳定，卸载重装后换新且不复用，纳入来源证明和预览摘要。目标租户由操作者确认，目标安装代次在本地解析，不能把来源引用当作目标主键。跨资源引用按类型和编码解析，编码变更需单独迁移。
- sourceVersion 表示该来源作用域的不可变快照序号。baseVersion 为可选的源侧提示，首次发布可省略，不能替代目标基线或提交版本。增量包包含选定项的完整期望值。移除须使用显式 RETIRE 并携带稳定键，不能从缺失推断。
- requires 只声明必要引用和兼容的业务契约版本。目标须核对稳定编码、资源类型、操作语义、受控字段与支持的范围。导出要求读取权限时，校验联合判定能力，不能自动补授 order.read。仅选绑定时，目标须有对应角色。缺少依赖或不兼容返回 422，首期无需通用依赖引擎。
- 预览摘要覆盖操作类型、输入及关联记录、目标和安装代次、基线、目标版本、选择、依赖、映射、冲突决议及影响范围。REAPPLY 仅接受有效的回滚记录引用、所选项和理由，按[重新应用规则](../runtime/config-release.md#reapply)核验关联链，重新确认并使用新幂等键。
- 遵循[通用 HTTP 状态](../engineering/api-conventions.md#errors)。来源不符返回 403，阻断项未消除不能提交。已提交但通知未完成时返回原记录及待同步状态。

## 后续自动化

CLI 仍复用 `access-center validate`、`diff` 和 `sync`，按需扩展 export 与 rollback 预览参数。在线模式由生产拉取已批准的同一不可变包。流水线只提交绑定的计划，不持有测试到生产的通用管理凭据。
