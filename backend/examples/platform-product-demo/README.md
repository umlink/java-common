# 商品 CRUD 示例

[商品接口](src/main/java/com/example/platform/admin/productdemo/controller/ProductController.java)使用独立的[请求](src/main/java/com/example/platform/admin/productdemo/dto/request)、[响应](src/main/java/com/example/platform/admin/productdemo/dto/response)和[权限配置](src/main/java/com/example/platform/admin/productdemo/security)，由[业务模块](src/main/java/com/example/platform/productdemo)处理数据和规则。[集成测试](src/it/java/com/example/platform/admin/productdemo/controller/ProductCrudIT.java)覆盖完整流程。

示例默认关闭，使用独立的 MySQL 8.4 演示库。商品归属来自已验证的 JWT 签发方和主体。每人可以使用相同的商品编码，编码区分大小写，允许 1 至 32 个英文字母、数字、下划线或连字符。

**最快体验**。准备[专用测试库变量](../../../README.md#mysql-集成测试)，在 `backend/` 运行以下命令。测试自动生成临时签名密钥和令牌，通过 Spring MVC 和 MySQL 执行完整流程，无需外部登录服务。测试只启用商品接口及文档。默认仓库会执行 Agent V1 和商品 V2，移除 Agent 的新项目仅执行商品 V2，商品样本随事务回滚。

```powershell
.\mvnw.cmd -pl applications/platform-admin -am "-Pproduct-demo,mysql-it" "-Dit.test=ProductCrudIT" clean verify
```

## 启动示例

Maven 的 `product-demo` 决定是否打包示例。Spring 的同名 profile 决定是否开放接口。复用 Admin 的 JWT 校验、分页和 HTTP 配置，默认发布包不含商品代码或 V2。集成测试放在 `src/it/java`，由示例构建的 Admin 测试阶段编译运行。

在 `backend/` 下准备独立空库，设置 `DEMO_DB_URL`、`DEMO_DB_USERNAME`、`DEMO_DB_PASSWORD` 和 [Admin JWT 变量](../../../README.md#启用-agent-业务)。下列命令只加载类路径配置，避免读取本地正式环境的 YAML。

在独立终端启动，清除其他部署遗留的 `SPRING_DATASOURCE_*`、`SPRING_FLYWAY_*` 和 JVM 数据库参数。示例用 `DEMO_DB_URL` 固定专用库。若地址为空、实际数据源、Hikari 或 Flyway 地址与它不一致，或另行指定了库名或 schema，启动会在连接数据库前失败。请核对地址和账号并移除冲突配置。[隔离验证](../../../docs/verification.md#数据库隔离)

```sh
sh ./mvnw -Pproduct-demo -pl applications/platform-admin -am clean package
java -jar applications/platform-admin/target-demo/platform-admin-demo-0.1.0-SNAPSHOT.jar --spring.config.location=classpath:/ --spring.profiles.active=product-demo,docs --server.address=127.0.0.1
```

Windows 将 `sh ./mvnw` 换成 `.\mvnw.cmd`。使用已有演示库前先核对[迁移范围和历史脚本](../../../README.md#admin-数据库迁移)。

## 调用接口

查询需要 `product.read`，写入需要 `product.write`。可以使用 Swagger UI 的 Authorize，也可在 POSIX Shell 中用同时含两个 scope 的访问令牌执行以下命令。

```sh
base=http://127.0.0.1:8080/api/product/admin/products
auth="Authorization: Bearer ${TOKEN:?请设置访问令牌}"
curl -H "$auth" -H 'Content-Type: application/json' -d '{"name":"笔记本","priceCents":1299}' "$base/BOOK-1"
curl -H "$auth" "$base?page=1&size=20"
curl -H "$auth" "$base/BOOK-1"
curl -H "$auth" -H 'Content-Type: application/json' -d '{"name":"记事本","priceCents":999}' "$base/BOOK-1/update"
curl -H "$auth" -X POST "$base/BOOK-1/delete"
```

创建返回 201，重复编码返回 `409 / ALREADY_EXISTS`。更新同时提交名称和价格，按最后一次成功写入生效。名称去除首尾空白后为 1 至 100 个字符，价格为 0 至 2147483647 整数分。名称必须为 JSON 字符串，价格必须为 JSON 数字，重复字段返回 400。列表按编码升序，页码从 1 开始，每页最多 100 条。删除为物理删除，成功返回 200 和空的 `data`。无权访问的其他用户商品与不存在的商品均返回 404。

Agent 和商品同时运行时使用 `--spring.profiles.active=agent,product-demo,docs`，两个业务共用 Admin 签发方和受众，按各自 scope 授权。已有数据库升级请先核对 [Admin 数据库迁移](../../../README.md#admin-数据库迁移)。
