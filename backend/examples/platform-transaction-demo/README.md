# 订单与库存示例

一个订单只含一种商品。用一个本地事务维护下单、库存和幂等，展示同一数据库上多个应用实例的行为。完成表示订单终态，示例不涉及收款、退款、物流或外部消息。

## 启动与迁移

在 `backend/` 执行 `sh ./mvnw -Ptransaction-demo -pl applications/platform-admin -am clean package`。将 `DEMO_DB_URL`、`DEMO_DB_USERNAME`、`DEMO_DB_PASSWORD` 指向专用 MySQL 演示库。配置 `ADMIN_JWT_ISSUER`、`ADMIN_JWT_AUDIENCE` 和 `ADMIN_JWT_JWK_SET_URI`，签发含 `order.write` 的测试令牌。仅在受控环境开启 `docs`。

在独立终端启动，清除其他部署遗留的 `SPRING_DATASOURCE_*`、`SPRING_FLYWAY_*` 和 JVM 数据库参数。示例用 `DEMO_DB_URL` 固定专用库。若地址为空、实际数据源、Hikari 或 Flyway 地址与它不一致，或另行指定了库名或 schema，启动会在连接数据库前失败。请核对地址和账号并移除冲突配置。[隔离验证](../../../docs/verification.md#数据库隔离)

```sh
java -jar applications/platform-admin/target-transaction-demo/platform-admin-transaction-demo-0.1.0-SNAPSHOT.jar --spring.config.location=classpath:/ "--spring.profiles.active=transaction-demo,docs"
```

使用全新的专用演示库。默认仓库的交易示例构建执行 Agent V1 和[订单与库存 V2.1](src/main/resources/db/examples/transactiondemo/V2_1__create_demo_orders.sql)。从模板移除 Agent 后，新库无需 V1。同时构建商品时还按版本顺序加载商品 V2，路由仍需分别启用。联合构建使用 `"-Pproduct-demo,transaction-demo"`，产物见[构建矩阵](../../../README.md#构建与启动)。如需在已执行 V2.1 的纯交易库新增 V2，改用新演示库按序迁移，保留旧库供回退。正式应用不使用演示库。

在空演示库完成迁移后，手动准备两件库存，避免应用启动时重复补货。

```sql
INSERT INTO demo_inventory (sku, available) VALUES ('BOOK-1', 2);
```

## HTTP 契约

根路径 `/api/transaction/admin/orders`。以下操作均使用 POST、Bearer 认证和 `order.write`。买家由已验证 JWT 的签发方和主体确定。缺少认证返回 401，缺少权限返回 403，操作他人或不存在的订单返回 404。

| 路径 | 输入 | 成功结果 |
| --- | --- | --- |
| 根路径 | 请求头 `Idempotency-Key`，JSON `{"sku":"BOOK-1","quantity":1}` | 201，`data.id` 为订单 UUID |
| `/{id}/cancel` | 无正文 | 200，`data` 为 null，取消并归还库存 |
| `/{id}/complete` | 无正文 | 200，`data` 为 null，完成并保留已扣库存 |

- 键区分大小写，长度 1 至 100，允许英文字母、数字和 `._:-`。SKU 区分大小写，长度 1 至 32，允许英文字母、数字、下划线和连字符。数量为 1 至 2147483647 的整数。输入格式错误返回 400。
- 同一买家同键同参重试返回最初的 ID，即使订单已取消也不重新下单。键随订单保留。同键异参返回 `409 / IDEMPOTENCY_KEY_REUSED`。库存不足或 SKU 无库存记录返回 `409 / STATE_CONFLICT`，不占用幂等键。
- `PLACED` 可以进入 `CANCELLED` 或 `COMPLETED`。相同终态可重放，互相切换返回 `409 / STATE_CONFLICT`。状态变更或归还库存失败则一起回滚。
- 请求超时或结果未知时，使用同一键和原参数核对，禁止换键盲重试。事务开始时临时拿不到连接返回 `503 / SERVICE_UNAVAILABLE`，重试仍须限制次数和总时长。

## 实现与验证

[OrderService](src/main/java/com/example/platform/transactiondemo/service/OrderService.java)先用订单唯一键认领请求，再按库存条件原子扣减。通过候选 ID 和实际 ID 判断是否首创，避免依赖 MySQL 对重复写入行数的返回设置。状态更新先锁定归属本人的订单，再按原状态更新。下单和取消都按订单、库存的顺序访问。

准备[隔离 MySQL 测试库](../../../README.md#mysql-集成测试)，在 `backend/` 执行 `sh ./mvnw "-Ptransaction-demo,mysql-it" clean verify`。[契约测试](src/it/java/com/example/platform/admin/transactiondemo/OrderContractIT.java)覆盖权限、非法输入、回滚、状态和文档。[双实例测试](src/it/java/com/example/platform/admin/OrderClusterIT.java)覆盖并发、连接池耗尽、恢复和在途请求。轻量压测另见[容量与恢复](../../../docs/verification.md#容量与恢复)。
