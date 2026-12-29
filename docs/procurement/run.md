# 启动采购工作台

[一期需求入口](README.md) · [配置样例](../../backend/config/application.example.yml) · [迁移与回退](design.md#实施与验证顺序)

准备 JDK 21、MySQL 8.4、Node.js 22.13+。下列命令以 PowerShell 为例。后端命令在 `backend/` 运行。使用空的专用演示库，账号只需该库的迁移和读写权限。不要复用旧示例库或正式库。

## 1. 构建与本机身份

```powershell
.\mvnw.cmd clean verify
.\mvnw.cmd test-compile org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.classpathScope=test" "-Dexec.mainClass=com.example.platform.support.LocalProcurementIssuer"
```

第二条命令仅用于本机演示。看到 `Local JWKS ready` 后保持窗口运行。它在回环地址以随机端口提供公钥，临时签发有效期一小时、带 `procurement.demo` 权限的访问令牌，位于 `target/procurement-local/access.jwt`。不要上传、截图或提交该文件。到期后重新运行第二条命令并重启后端。

已有可信身份服务时省略第二条命令，在私有配置中填写 `admin.security.issuer/audience/jwk-set-uri`。使用该服务签发的 RS256 JWT，包含受信 `iss`、有效 `aud`、非空 `sub`、`exp` 和 `scope=procurement.demo`。

## 2. 启动后端

新开终端。在当前进程注入 `SPRING_DATASOURCE_USERNAME` 和 `SPRING_DATASOURCE_PASSWORD`。下面假定已建好 `procurement_demo` 空库。连接地址按实际情况替换。使用本机身份时只读取随包配置和上一步生成的公钥地址。

```powershell
$env:SPRING_DATASOURCE_URL = 'jdbc:mysql://127.0.0.1:3306/procurement_demo?connectionTimeZone=UTC&connectTimeout=3000&socketTimeout=10000'
java -jar target/build/java-common-0.1.0-SNAPSHOT.jar "--spring.config.location=classpath:/,file:./target/procurement-local/issuer.properties" "--spring.profiles.active=procurement,docs"
```

使用已有身份服务时去掉 `--spring.config.location` 参数，按[常规方式](../../README.md#按需启用基础设施)加载私有配置。`procurement` 已包含 `persistence,admin`。`docs` 只用于查看本地 `/swagger-ui.html` 或 `/v3/api-docs`。首次启动由 Flyway 建立四张业务表，后续启动只应用新增迁移。

首次启动成功后，在 MySQL 客户端连接该演示库并使用 utf8mb4，工作目录为 `backend/`。执行一次下列命令导入 [50 种模拟商品](../../backend/demo/procurement/seed.sql)。普通启动不自动导入、不重置库存。

```sql
SOURCE demo/procurement/seed.sql
```

## 3. 启用对话

默认关闭模型，固定库存与采购单页面可独立使用。要使用对话，在启动 Java 的终端中设置下列环境变量后启动或重启后端。仅使用模拟数据，查询所需信息会送至配置的模型。

| 环境变量 | 取值 |
| --- | --- |
| `PROCUREMENT_AI_ENABLED` | `true` |
| `PROCUREMENT_AI_BASE_URL` | 支持 Chat Completions、流式返回和工具调用的兼容 API 根地址，包含服务要求的版本路径，如 `https://gateway.example.com/v1` |
| `PROCUREMENT_AI_MODEL` | 该服务的模型 ID |
| `PROCUREMENT_AI_API_KEY` | 由本机环境或密钥服务注入，不交给前端 |
| `PROCUREMENT_AI_DISABLETHINKING` | 可选，模型支持 `thinking.type=disabled` 时可设 `true` |

[模型默认配置](../../backend/src/main/resources/procurement.yml)含并发、耗时、工具和会话限制。反向代理需关闭 SSE 缓冲并允许长连接。模型不可用时，可直接访问库存和采购单页面。

## 4. 打开工作台

另开终端，在 `frontend/web/` 运行。以下命令关闭 OpenUI 安装遥测，并通过 npm 11 按锁文件安装依赖，无需修改全局 npm 版本。已使用 npm 11 时可直接运行 `npm ci`。

```powershell
$env:OPENUI_TELEMETRY_DISABLED = '1'
npm exec --yes --package=npm@11 -- npm ci
npm run dev -- --host 127.0.0.1
```

打开 Vite 输出的本地地址，粘贴短期访问令牌。令牌只存在页面内存中，刷新后需重新输入。开发代理默认将 `/api` 转发到 `http://127.0.0.1:8080`，可用 `BACKEND_URL` 调整目标。按[演示主线](README.md#演示主线)操作。首次使用时应看到 50 种商品、2 种缺货、6 种库存不足。测试收货和取消两条路径时先取消，再重新建单并收货。

静态部署使用 `npm run build` 生成的 `dist/`，由同源入口转发 API，保留 Authorization 和 Idempotency-Key 请求头。若变更后端 `platform.api.prefix`，同步调整 `VITE_API_PREFIX` 和代理匹配路径。生产环境或非本机访问须使用 HTTPS，工作台使用浏览器安全上下文生成会话和幂等键。

## 验证

- 后端在 `backend/` 设置 `PROCUREMENT_TEST_DB_URL`、`PROCUREMENT_TEST_DB_USERNAME` 和 `PROCUREMENT_TEST_DB_PASSWORD`。URL 使用 `jdbc:mysql://.../procurement_test?connectionTimeZone=UTC` 格式，库名必须以 `_test` 结尾。执行 `.\mvnw.cmd "-Pmysql-it" clean verify`。未提供 URL 时跳过采购集成测试。用例自建和清理测试数据，无需导入演示数据，无需付费模型。
- [旧示例组合验证](../../README.md#mysql-集成测试)另用 `AGENT_TEST_DB_*` 指向独立库。两组变量同时设置可一次验证两个范围。
- 前端在 `frontend/web/` 执行 `npm run prompt -- --check`、`npm test`、`npm run build`。改动[组件库](../../frontend/web/src/assistant/library.tsx)后执行 `npm run prompt` 更新后端提示描述，重新构建后端。
