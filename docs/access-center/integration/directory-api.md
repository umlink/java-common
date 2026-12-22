# 用户目录与人员选择

[资料来源](../database/users.md#read-model) · [缓存时效](../runtime/cache.md) · [合作方接口](third-party.md#api)

<a id="profiles"></a>

## 高频用户基础信息查询

本接口只提供授权范围内的展示资料，个人详情、联系方式、偏好和扩展值按用途单独读取。

订单列表有 100 行、12 名经办人时，先过滤订单再去重。冷、热和混合缓存使用同一批量接口。单批只发一次目录请求，热缓存仍验证资格，但可省去资料传输。

请求示例，POST /api/v1/directory/members/batch-get：

```json
{
  "tenantId": "tenant-a",
  "memberIds": ["m10", "m11", "m12"],
  "knownVersions": {"m10":"p11-m2","m12":"p4-m2"},
  "knownVisibilityVersion":"42",
  "fields": ["displayName", "avatarUrl"]
}
```

```json
{
  "code": "OK",
  "message": "成功",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4731",
  "data": {
    "items": [
      {"memberId":"m10","displayName":"张三","avatarUrl":null,"version":"p12-m2"}
    ],
    "unchangedIds": ["m12"],
    "unavailableIds": ["m11"],
    "visibilityVersion": "42"
  }
}
```

- 允许以 userIds 替代 memberIds，两种键只能选一种。结果按输入键关联，同时返回解析出的当前 memberId。userIds 只查询当前有效任职，不用于历史和原委托重放，首期该模式始终返回获准的资料，不复用旧成员缓存。单批最多建议 100 个去重 ID。
- 验证服务身份、应用所属租户、目录读取资格和调用者的人员可见范围。按用户委托时取服务与用户权限交集。未授权调用整体拒绝。对单个越界、已离开或不存在的人员统一返回不可用，避免泄露成员关系。
- 默认仅提供展示名及头像。部门、岗位按需申请，手机号、邮箱等敏感字段单独授权并脱敏，不进入共享基础缓存。资料不可用于登录、授权或判断成员状态。

## 缓存命中时的访问检查

knownVersions 与 knownVisibilityVersion 可省略。先按同一作用域和同一判定版本校验所有目标及字段。仅当可见范围、字段集、主体、资料版本和缓存有效期均匹配才返回 unchangedIds。其余获准项返回完整裁剪值，禁止跨范围拼接旧字段。不可用项清理旧值。三组互斥且覆盖所有输入键。范围发生变化时返回新版本及获准的完整结果，组装中版本变化则丢弃并有限重试，仍冲突返回不可用。多批须重验，不拼接不同范围版本。详见[缓存策略](../runtime/cache.md)。

## 人员搜索和选择

内部路径与游标格式见[接口约定](../engineering/api-conventions.md)。GET /directory/members 支持 tenantId、keyword、departmentId、cursor、limit，复用同一路径进行分页与搜索。GET /directory/departments/tree 按 parentId 懒加载可见部门。先限制可见范围再匹配、排序和分页，游标绑定访问主体、查询和范围版本，失效后重新查询。

默认只选有效成员，支持姓名和成员编号。重名以获准展示的部门和工号区分。批量回显已选项，失效项提示重新选择。MemberPicker、DepartmentPicker 优先复用数据接口与选择逻辑，项目决定组件外观。提交时业务后端复核目标资格，不能相信前端已选结果。

人员导入属于 Admin 管理写入，与 Runtime 目录查询分开。批量导入先预览重复项、来源冲突和无效部门，按行返回错误，重复批次幂等。导入人员不会默认授予业务角色。
