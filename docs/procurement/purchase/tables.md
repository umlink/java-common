# 采购表结构

[采购事务](design.md) · [共用存储约定](../design.md)

采购模块拥有两表。单号同时作为内部主键和对外标识。单内按 SKU 唯一，原单不做行级编辑。除注明可空外全部非空。

## purchase_order

| 字段 | MySQL 类型 | 约束与用途 |
| --- | --- | --- |
| `order_no` | CHAR(36) ASCII | 主键，服务端生成 UUID，ascii_bin |
| `owner_issuer` | VARCHAR(320) | 受信令牌发行方 |
| `owner_subject` | VARCHAR(255) | 发行方内主体 |
| `creation_key` | CHAR(36) ASCII | 对应请求幂等键，ascii_bin |
| `supplier` | VARCHAR(100) | 确认时同一供应商名称快照 |
| `status` | VARCHAR(12) ASCII | `PENDING / RECEIVED / CANCELLED` |
| `remark` | VARCHAR(255) | 可空，用户备注 |
| `created_at` | DATETIME(3) | 首次创建时间 |
| `finished_at` | DATETIME(3) | 可空，收货或取消时间 |

- 主体两列使用 utf8mb4_0900_bin 精确比较。唯一键 `(owner_issuer, owner_subject, creation_key)`，键与订单同寿命。主体长度对齐[发行方校验](../../../backend/src/main/java/com/example/platform/framework/security/jwt/AdminJwtProperties.java)与[主体校验](../../../backend/src/main/java/com/example/platform/framework/security/jwt/AdminJwtConfig.java)。
- 索引 `(owner_issuer, owner_subject, created_at DESC, order_no DESC)` 服务本人列表。CHECK 限定待入库时完成时间为空，两种终态时完成时间非空。终态互斥由主单行锁和状态转换保证。
- 仅本人可执行操作，因此归属主体也是本期业务操作者。若允许代收货，再单独记录经办人。单据保留，不做物理删除。

## purchase_order_item

| 字段 | MySQL 类型 | 约束与用途 |
| --- | --- | --- |
| `order_no` | CHAR(36) ASCII | 外键指向本模块 `purchase_order.order_no`，ascii_bin |
| `sku` | VARCHAR(32) ASCII | 稳定商品标识，ascii_bin，不跨模块建外键 |
| `name` | VARCHAR(100) | 下单时商品名 |
| `unit_price_cents` | INT | 下单时采购单价，正整数分 |
| `quantity` | INT | 原单件数，正整数 |
| `confirmed_version` | BIGINT | 表单确认的商品库存版本，登记在途前的值 |

主键 `(order_no, sku)`，索引 `(sku, order_no)` 用于按商品查单。CHECK 限制价格、数量和版本均大于 0。单价与数量决定行金额，行求和决定整单金额。无需持久化小计、总额、独立行 ID 或额外请求指纹。利用主单和明细保存的原始输入即可核对同键重放。
