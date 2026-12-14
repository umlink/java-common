# 认证与授权

[`framework.security`](../../backend/src/main/java/com/example/platform/framework/security/ApiSecurityConfig.java) 提供无状态安全链。默认仅公开健康总览、存活和就绪探针的精确 GET 路径，未匹配请求由兜底链拒绝。[文档端点](http-api.md#openapi)按 OpenAPI 和 Swagger UI 开关开放。

- **管理端。** `admin/config/` 按路由检查已验证的 scope 或角色。创建 Agent、开通用户和管理模型分别要求 `agent.write`、`user.write` 和 `chat.model.write`。
- **H5。** 单独定义路由权限，不沿用管理权限。登录、恢复和退出遵循[H5 认证契约](../h5-user-auth.md)。聊天接口校验用户 Bearer JWT，用例再校验资源归属。
- **JWT。** 通过 HTTPS 传递 Bearer 令牌。校验允许的签名算法、签名、精确 issuer、目标 audience、必需的 exp 和主体，按有界时钟偏差检查有效期及可选 nbf。按发行方契约核对用途，仅从受信配置获取公钥或 JWKS，按 kid 支持缓存与轮换。[JWT 安全实践](https://www.rfc-editor.org/rfc/rfc8725)
- **资源授权。** 以 issuer 与 subject 识别主体。用例按业务数据判断记录可见范围，有租户隔离时从可信上下文取租户。路径和正文中的资源 ID 只标识目标。契约要求隐藏资源存在性时，缺失和不可见均返回 404。
- **安全链。** 认证失败由 `AuthenticationEntryPoint` 输出 401，权限不足由 `AccessDeniedHandler` 输出 403，保留协议头、业务错误码和 traceId。发行、刷新、撤销、轮换按身份提供方契约处理。要求即时撤权时明确传播方式和生效时限。

经实际过滤链验证有效令牌、过期、错误签名或 issuer/audience、缺少权限。资源存在归属差异时覆盖跨主体访问，断言状态、协议头、错误体及 traceId。[Spring Security JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)
