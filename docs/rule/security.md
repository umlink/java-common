# 认证与授权

`platform-framework` 的 `framework.security` 提供无状态安全链及统一 401/403 响应。默认仅公开健康总览、存活和就绪探针的精确 GET 路径，其余请求默认拒绝。Admin 在本端 `config/` 装配 Agent 路由和写权限；H5 在接入受保护接口时配置本端规则。

- JWT 经 HTTPS Bearer 传递。资源服务校验允许的签名算法、签名、精确 issuer、目标 audience、必需的 exp 和主体，按有界时钟偏差检查有效期及可选 nbf。按发行方契约核对令牌用途；仅从受信配置获取公钥或 JWKS，按 kid 支持缓存与轮换。[JWT 安全实践](https://www.rfc-editor.org/rfc/rfc8725)
- 仅将已验证的 scope/role 映射为权限。用 issuer 与 subject 识别主体；资源级授权在用例内结合可信租户和业务数据完成，检查路径和正文中的资源 ID。需要隐藏资源存在性时，缺失和不可见均返回 404。
- 认证失败由 `AuthenticationEntryPoint` 输出 401，权限不足由 `AccessDeniedHandler` 输出 403，保留协议头、业务错误码和 traceId。发行、刷新、撤销、轮换按身份提供方契约处理；要求即时撤权时明确传播方式和生效时限。

**验证**：经实际过滤链验证有效令牌、过期、错误签名或 issuer/audience、缺少权限。资源存在归属差异时覆盖跨主体访问；断言状态、协议头、错误体及 traceId。[Spring Security JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)
