# 认证与授权

`platform-framework` 的 `framework.security` 提供无状态安全链及统一 401/403 响应。默认仅公开健康总览、存活和就绪探针的精确 GET 路径，未匹配访问规则的请求由兜底链拒绝。文档读取权限随 OpenAPI 和 Swagger UI 的开关生效。Admin 在 `security/` 验证 JWT，在 `agent/security/` 声明业务权限，商品权限在[示例模块](../../backend/examples/platform-product-demo/src/main/java/com/example/platform/admin/productdemo/security)中声明，与 Controller 复用所属业务的路由常量；H5 在接入受保护接口时配置本端规则。[文档端点范围](http-api.md#openapi)

- JWT 经 HTTPS Bearer 传递。资源服务校验允许的签名算法、签名、精确 issuer、目标 audience、必需的 exp 和主体，按有界时钟偏差检查有效期及可选 nbf。按发行方契约核对令牌用途；仅从受信配置获取公钥或 JWKS，按 kid 支持缓存与轮换。[JWT 安全实践](https://www.rfc-editor.org/rfc/rfc8725)
- 安全链按已验证的 scope/role 判断能否调用接口，以 issuer 与 subject 识别主体。用例按业务数据检查能否访问目标记录；有租户隔离时从可信上下文取租户。路径和正文中的资源 ID 只标识目标。契约要求隐藏资源存在性时，缺失和不可见均返回 404。
- 认证失败由 `AuthenticationEntryPoint` 输出 401，权限不足由 `AccessDeniedHandler` 输出 403，保留协议头、业务错误码和 traceId。发行、刷新、撤销、轮换按身份提供方契约处理；要求即时撤权时明确传播方式和生效时限。

新增操作先明确允许的主体、操作和资源范围，再声明 HTTP 方法与路径。检查现有通配路径和单段路径变量能否匹配新接口，尤其是审批、发布、导入等独立操作。安全链兜底拒绝，测试允许、缺少权限及跨主体访问。示例见[商品权限与路由检查](../../backend/examples/platform-product-demo/src/it/java/com/example/platform/admin/productdemo/controller/ProductCrudIT.java)。

## JWKS 地址

Admin 通过 `admin.security.*` 绑定公共验证参数。同一应用内启用的业务共享签发方与受众，按 scope 分别授权。旧 Agent 部署的兼容键仅供[配置迁移](../../README.md#启用-agent-业务)，新增业务不再定义独立的公共 JWT 配置。`jwk-set-uri` 默认要求带主机名的 HTTPS 地址，不接受用户信息、片段或超出 1–65535 的显式端口。仅本地测试公钥服务使用 `admin.security.allow-http-loopback=true`（Agent 兼容原键），允许字面地址 `http://127.0.0.1`。部署时保持默认关闭。测试覆盖公钥轮换、缓存命中和公钥服务不可用时对未知密钥的拒绝。

**验证**：经实际过滤链验证有效令牌、过期、错误签名或 issuer/audience、缺少权限。资源存在归属差异时覆盖跨主体访问；断言状态、协议头、错误体及 traceId。[Spring Security JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)

## 公钥服务故障

受保护的 JSON 接口使用 `ApiSecurityConfig.bearer`。无效令牌返回 401，权限不足返回 403。需要刷新公钥且 JWKS 暂时不可用时返回 `503 / SERVICE_UNAVAILABLE`，不返回登录挑战，不执行写入。已缓存的有效公钥仍可按验证器策略使用。配置 `admin.security.connect-timeout` 和 `read-timeout` 限制等待。使用[打包测试](../../backend/applications/platform-admin/src/test/java/com/example/platform/admin/agent/PackagedAdminIT.java)验证公钥服务返回错误、读取超时、零写入和恢复后的同键重试。
