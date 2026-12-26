# 认证与授权

`framework.security` 包提供无状态安全链及统一的认证和授权错误响应。默认仅公开健康总览、存活和就绪探针的精确 GET 路径，未匹配访问规则的请求由兜底链拒绝。文档读取权限随 OpenAPI 和 Swagger UI 的开关生效。各业务在 `web/admin/security/` 声明受限路由和权限，共用 `ApiSecurityConfig.bearer`。管理端安全链用 `@Qualifier("adminJwtDecoder")` 指定校验器，避免其他端新增的默认校验器改变管理端对签发方和受众的校验。新增 H5 接口时单独定义 H5 路由权限，不能沿用管理权限。[文档端点范围](http-api.md#openapi)

- JWT 经 HTTPS Bearer 传递。资源服务校验允许的签名算法、签名、精确 issuer、目标 audience、必需的 exp 和主体，按有界时钟偏差检查有效期及可选 nbf。按发行方契约核对令牌用途；仅从受信配置获取公钥或 JWKS，按 kid 支持缓存与轮换。[JWT 安全实践](https://www.rfc-editor.org/rfc/rfc8725)
- 安全链按已验证的 scope/role 判断能否调用接口，以 issuer 与 subject 识别主体。用例按业务数据检查能否访问目标记录；有租户隔离时从可信上下文取租户。路径和正文中的资源 ID 只标识目标。契约要求隐藏资源存在性时，缺失和不可见均返回 404。
- 令牌缺失或无效由 `AuthenticationEntryPoint` 输出 401，权限不足由 `AccessDeniedHandler` 输出 403，保留 Bearer 协议头、业务错误码和 traceId。发行、刷新、撤销、轮换按身份提供方契约处理。要求即时撤权时明确传播方式和生效时限。
- Agent 的 Bearer 过滤器将认证服务故障交给 [BearerErrorHandler](../../backend/src/main/java/com/example/platform/framework/security/BearerErrorHandler.java)。验签需要拉取公钥但 JWKS 服务不可用时，返回 `503 / SERVICE_UNAVAILABLE`，不发送 `WWW-Authenticate`。公钥服务正常且找不到令牌指定的密钥时仍返回 401。

经实际过滤链验证有效令牌、过期、错误签名或 issuer/audience、缺少权限，断言状态、协议头、错误体及 traceId。资源存在归属差异时覆盖跨主体访问。[Spring Security JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)

[打包应用测试](../../backend/examples/agent-demo/src/test/java/com/example/platform/modules/agentdemo/PackagedAgentIT.java)在无公钥缓存时分别模拟 JWKS 返回 503 和读取超时，核对响应、日志、零写入及恢复后重试。轮换测试先缓存旧公钥，再用新的 `kid` 触发刷新，验证刷新后已移除的旧密钥不再被接受。发布新密钥时须考虑缓存刷新时间。

## JWKS 地址

启用 `admin` 时，[`AdminJwtProperties`](../../backend/src/main/java/com/example/platform/framework/security/jwt/AdminJwtProperties.java) 检查 `admin.security.jwk-set-uri`。公钥请求的 `connect-timeout` 默认 2 秒，`read-timeout` 默认 3 秒，最小为 1 毫秒。使用受信发行方的 HTTPS 地址，必须包含主机，不能包含用户信息或片段。指定端口时范围为 1–65535。

为兼容集成测试的临时公钥服务，HTTP 仅允许字面地址 `127.0.0.1` 且必须显式指定端口。该限制按地址生效，部署时仍应使用 HTTPS。
