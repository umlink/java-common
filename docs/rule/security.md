# 认证与授权

`platform-framework` 的 `framework.security` 提供无状态安全链及统一 401/403 响应。默认仅公开健康总览、存活和就绪探针的精确 GET 路径，未匹配访问规则的请求由兜底链拒绝。文档读取权限随 OpenAPI 和 Swagger UI 的开关生效。Admin 在本端 `config/` 装配 Agent 路由和写权限；H5 在接入受保护接口时配置本端规则。[文档端点范围](http-api.md#openapi)

- JWT 经 HTTPS Bearer 传递。资源服务校验允许的签名算法、签名、精确 issuer、目标 audience、必需的 exp 和主体，按有界时钟偏差检查有效期及可选 nbf。按发行方契约核对令牌用途；仅从受信配置获取公钥或 JWKS，按 kid 支持缓存与轮换。[JWT 安全实践](https://www.rfc-editor.org/rfc/rfc8725)
- 安全链按已验证的 scope/role 判断能否调用接口，以 issuer 与 subject 识别主体。用例按业务数据检查能否访问目标记录；有租户隔离时从可信上下文取租户。路径和正文中的资源 ID 只标识目标。契约要求隐藏资源存在性时，缺失和不可见均返回 404。
- 认证失败由 `AuthenticationEntryPoint` 输出 401，权限不足由 `AccessDeniedHandler` 输出 403，保留协议头、业务错误码和 traceId。发行、刷新、撤销、轮换按身份提供方契约处理；要求即时撤权时明确传播方式和生效时限。

## JWKS 地址

Admin 启用 Agent 时，`agent.security.jwk-set-uri` 默认要求带主机名的 HTTPS 地址，不接受用户信息、片段或超出 1–65535 的显式端口。仅本地测试公钥服务使用 `agent.security.allow-http-loopback=true`，允许字面地址 `http://127.0.0.1`。部署时保持默认关闭。测试覆盖公钥轮换、缓存命中和公钥服务不可用时对未知密钥的拒绝。

**验证**：经实际过滤链验证有效令牌、过期、错误签名或 issuer/audience、缺少权限。资源存在归属差异时覆盖跨主体访问；断言状态、协议头、错误体及 traceId。[Spring Security JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)
