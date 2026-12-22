# 数据约定

[总览](../README.md) · [授权事务](permissions.md#transaction)

自研库仅使用 MySQL 8.4 LTS / InnoDB。外部产品使用自身数据库。仅实现选型确认的表，物理结构以[版本化迁移](../engineering/development.md#sql)为准。

## 字段、标识与时间

- 表名和列名使用小写 snake_case，默认 `utf8mb4`、`utf8mb4_0900_bin`。沿用模板 UUID 存储，应用生成小写带连字符的标准文本，主键与引用统一 `CHAR(36) CHARACTER SET ascii COLLATE ascii_bin`。HTTP ID 仍为不透明字符串。复合外键包含租户，涉及安装时同时限定应用与代次。被引用组合显式唯一。
- 稳定业务编码去首尾空白并转小写，禁止空值和复用。issuer、subject、client_id、外部引用及幂等键按原文精确匹配，使用有界 VARCHAR 和上述区分大小写的排序规则，不做展示名归一。明确长度上限，核对完整联合索引字节预算，不以截断前缀判唯一。
- 时间点用 `DATETIME(3)`，应用按 UTC 写入和还原，连接会话设为 `+00:00`。入口统一到毫秒再比较、生成摘要与落库，HTTP 用 UTC ISO 8601。业务日期用 DATE。有效期左闭右开，开始必填，结束可为 NULL 表示无截止，否则须晚于开始。可选区间未启用时按专题定义处理。
- 扩展对象和受限快照使用原生 JSON。写入前校验类型、大小、重复键及允许字段。高频过滤、索引、关联和唯一键优先用独立列。发布包证明和内容摘要按[包契约](../integration/release-api.md)验证，不能依赖[数据库 JSON 重新序列化](https://dev.mysql.com/doc/refman/8.4/en/json.html)的字节顺序。

<a id="current"></a>

## 当前记录与历史

- 默认列非空。只约束未结束记录时，用[生成列](https://dev.mysql.com/doc/refman/8.4/en/create-table-generated-columns.html) `current_mark TINYINT GENERATED ALWAYS AS (CASE WHEN ended_at IS NULL THEN 1 ELSE NULL END) STORED`，按各表实际结束列或状态替换条件。建立 `UNIQUE (业务键列…, current_mark)`。利用[唯一索引可包含多条 NULL](https://dev.mysql.com/doc/refman/8.4/en/create-index.html)保留历史。除明确可缺省的标识外，业务键各列必须非空。
- 当前记录表示生命周期尚未关闭。生成列只看确定的行内字段，不引用当前时间。是否可访问另按实际时刻和限制判定。允许预约的多段关系按[时段冲突检查](permissions.md#period)处理。
- 可变记录带 created_at、updated_at 和递增 version。条件更新核对旧版本与影响行数。幂等键按调用方、作用域、操作及键去重，键列均非空，同键异内容报冲突。
- 有历史引用的主体以停用、离开或废弃结束，关联默认限制删除。只对无独立历史价值的附属行显式级联。隐私清理按保留目的另行脱敏或删除，不将软删除视作已清理。
- 增量迁移先兼容旧读写、回填核对，再切换和收紧约束。内置资源按稳定编码幂等初始化，禁止重跑时恢复管理员或覆盖已撤销的授权。

<a id="versions"></a>

## 版本用途

| 类型 | 范围与职责 |
| --- | --- |
| 行版本 | 单行并发修改，不能代替授权版本 |
| 展示版本 | 用户和成员各自维护，组合展示须比较两者。头像签发地址另受有效期限制 |
| 授权版本 | 租户应用的有效权限变化。目录可见性首期从授权版本、当前主体、客户端与可见范围派生，不能只看资料版本 |
| 配置版本 | 应用目录或租户配置的不可变快照，用于发布。源和目标各自编号，不能跨环境直接比较 |

版本只在同一类型、来源、作用域与代次内比较。schemaVersion 表达格式兼容性。扩展属性和第三方授权按需保留领域版本，不要求每个查询新增计数器。
