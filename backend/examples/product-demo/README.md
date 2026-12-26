# 商品 CRUD 示例

作为新增正式业务的参考，展示访问端、用例、领域和 Mapper 的分工。正式业务按[接入清单](../../../docs/rule/modules.md#模块接入清单)开发，不依赖本目录。

先核对[示例数据库隔离](../../../docs/rule/infrastructure.md#示例数据库隔离)，在 `backend/` 执行 `sh ./mvnw -Pexamples clean package`。设置 `DEMO_DB_URL`、`DEMO_DB_USERNAME`、`DEMO_DB_PASSWORD` 指向独立的空 MySQL 演示库。设置 `ADMIN_JWT_ISSUER`、`ADMIN_JWT_AUDIENCE` 和 `ADMIN_JWT_JWK_SET_URI`。在本地运行：

```sh
java -jar target/build-examples/java-common-examples-0.1.0-SNAPSHOT.jar --spring.config.location=classpath:/ --spring.profiles.active=product-demo,docs
```

商品和 Agent 共用示例迁移序列。商品模式按顺序执行 Agent V1 与商品 V2，默认不开放 Agent 接口，不注册 Agent Mapper。同时演示时使用 `agent,product-demo,docs`，共用 DEMO 数据库及管理端认证配置。不要将演示数据库指向已有业务库。

接口根路径为 `/api/product/admin/products`，所有查询、更新和删除均按 JWT 的签发方和主体限定归属。商品编码区分大小写，允许 1 至 32 位字母、数字、下划线或连字符。价格单位为分。

| 方法 | 相对路径 | 权限 | 用途 |
| --- | --- | --- | --- |
| POST | `/{sku}` | `product.write` | 创建，重复返回 409 |
| GET | `?page=1&size=20&sku=BOOK-1` | `product.read` | 按编码升序分页，可选编码精确过滤，单页最多 100 条 |
| GET | `/{sku}` | `product.read` | 查询详情 |
| POST | `/{sku}/update` | `product.write` | 更新 |
| POST | `/{sku}/delete` | `product.write` | 删除 |

使用带读写权限的测试令牌，在 Swagger UI 授权或执行：

```sh
base=http://127.0.0.1:8080/api/product/admin/products
curl -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -d '{"name":"笔记本","priceCents":1299}' "$base/BOOK-1"
curl -H "Authorization: Bearer $TOKEN" "$base?page=1&size=20"
curl -H "Authorization: Bearer $TOKEN" "$base/BOOK-1"
curl -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -d '{"name":"记事本","priceCents":999}' "$base/BOOK-1/update"
curl -X POST -H "Authorization: Bearer $TOKEN" "$base/BOOK-1/delete"
```

[集成测试](src/test/java/com/example/platform/modules/productdemo/web/admin/controller/ProductCrudIT.java)覆盖重复创建、越权、错误类型、幂等更新、分页及文档契约。
