# 库存表结构

[库存设计](design.md) · [共用存储约定](../design.md)

单仓、一个 SKU 一份库存，商品无独立维护流程。将确认所需的名称、价格和库存放在同一行，锁定一行即可核实一条采购明细。出现多仓共用商品或独立商品主数据后，再按 SKU 与仓库拆分。库存流水独立保留，因为当前余额无法证明一笔操作发生过几次。

## inventory_item

库存模块拥有。所有字段非空。SKU 在演示库内稳定、区分大小写，不复用。供应商用规范化后的唯一名称分组。

| 字段 | MySQL 类型 | 约束与用途 |
| --- | --- | --- |
| `sku` | VARCHAR(32) ASCII | 主键，ascii_bin，字母、数字、下划线、短横线 |
| `name` | VARCHAR(100) | 商品名，允许重名 |
| `category` | VARCHAR(40) | 分类筛选和统计 |
| `supplier` | VARCHAR(100) | 默认供应商 |
| `unit_price_cents` | INT | 采购单价，正整数分 |
| `active` | BOOLEAN | 默认启用，停用保留历史 |
| `on_hand` | INT | 现货，非负 |
| `in_transit` | INT | 在途，非负，默认 0 |
| `safety_qty` | INT | 安全库存，大于 0 |
| `target_qty` | INT | 目标库存，不小于安全库存 |
| `version` | BIGINT | 从 1 开始，每次影响确认的变动加 1 |

以 CHECK 约束价格、数量和阈值。登记在途后应保证现货与在途之和能装入现货字段，避免批准一笔无法入库的订单。预计库存、现货状态、缺口和建议量按需计算。演示规模按主键读写，小表统计先不增加组合索引。

## inventory_record

库存模块拥有。只追加，全部非空。每个订单动作每 SKU 一行，期初现货由独立演示数据给出，在途从 0 开始。记录单号用于追溯，不反向依赖采购表。

| 字段 | MySQL 类型 | 约束与用途 |
| --- | --- | --- |
| `order_no` | CHAR(36) ASCII | 采购单号，ascii_bin |
| `sku` | VARCHAR(32) ASCII | 外键指向 `inventory_item.sku`，同字符集与排序规则 |
| `action` | VARCHAR(12) ASCII | CHECK 限定 `ORDERED / RECEIVED / CANCELLED` |
| `quantity` | INT | 正数，表示本次处理的原单件数 |
| `occurred_at` | DATETIME(3) | 本次操作时间 |

主键 `(order_no, sku, action)` 防止同一动作重复记账。索引 `(sku, occurred_at)` 支持按商品追溯并覆盖外键前缀。数量方向按[采购状态表](../purchase/requirements.md#查单与收货)解释，不重复存前后余额。单据的归属与终态由采购模块维护。

## 对账

按 SKU 分别核对以下等式。核对使用同一静止数据集，集成测试分别读取两方结果，不在生产 Mapper 中跨模块查表。

- 在途 = ORDERED 件数 − RECEIVED 件数 − CANCELLED 件数 = 全部待入库单该 SKU 数量之和。
- 现货 = 期初现货 + RECEIVED 件数。
- 每条采购明细有一条 ORDERED，终态时再有且仅有一条对应的终态流水，数量均与原明细相同。
