# H5 用户与登录

H5 用户由管理员开通。页面不提供注册，不生成默认账号，不复用 H5 用户 JWT 访问管理接口。H5 与 Admin 继续共用一份 Spring Boot JAR，但权限链独立。

## 启用

- 使用 `chat,h5-auth` profiles，并配置现有 MySQL、Redis、模型与接纳开关。用户迁移是 `V3__create_h5_user.sql`，不改已有会话和 Agent 数据。
- `CHAT_JWT_ISSUER`、`CHAT_JWT_AUDIENCE` 同时约定本地 H5 JWT 的签发和验证。各实例使用同一组外部挂载的 RSA 密钥：`H5_JWT_PRIVATE_KEY=file:/绝对路径/h5-private.pem`（PKCS#8），`H5_JWT_PUBLIC_KEY=file:/绝对路径/h5-public.pem`（SPKI），至少 2048 位。不要把私钥写进 Git、JAR 或前端环境变量。不开启 `h5-auth` 时，`chat` 仍按已有外部 JWKS 配置使用。
- 设置现有管理端的 `AGENT_JWT_ISSUER`、`AGENT_JWT_AUDIENCE`、`AGENT_JWT_JWK_SET_URI`。必须使用来自管理端签发机构的有效访问令牌，且具有独立的 `user.write` scope。管理端凭证发放沿用现有身份系统，本功能不会自行发放管理员权限。
- 浏览器端用 HTTPS 同源访问 `/chat/` 与 API。测试仅在直连 IPv4 loopback 时可显式启用 `H5_ALLOW_INSECURE_LOOPBACK_COOKIE=true`，使用不同的开发 Cookie 名称。生产保持关闭。代理不缓存认证 JSON 或 SSE；管理入口按部署策略限制网络访问和请求体大小。

## API

以下为默认路径，接受项目统一的 JSON 响应。示例凭据由管理员通过安全渠道交接，不写入示例配置或运行日志。

| 接口 | 调用与返回 |
| --- | --- |
| `POST /api/user/admin/users` | 管理端 Bearer JWT + `user.write`，JSON `username`、`password`。返回 `201` 和用户 ID、账号；账号已存在为 `409`。H5 JWT 不可调用。 |
| `POST /api/user/h5/login` | 同源 JSON，`username`、`password`；成功返回 `userId`、短期 `accessToken`，并写入 HttpOnly 会话 Cookie。无效账号和密码的返回相同。 |
| `POST /api/user/h5/session` | 同源 JSON 空对象和会话 Cookie，返回当前用户的新访问令牌。刷新或令牌到期时恢复；会话失效返回 `401`。 |
| `POST /api/user/h5/logout` | 同源 JSON 空对象，销毁服务端会话并清除 Cookie。不把退出当成取消模型任务。 |

三个 H5 认证操作要求 `Content-Type: application/json` 和请求头 `X-H5-Client: web`，拒绝浏览器标记的跨站请求。不对这些路径开启跨源请求。聊天始终发送 Bearer JWT，不能用 Cookie 访问。

账号名 3–64 位，使用小写 ASCII 字母、数字及 `._-`，首字符需为字母或数字；去掉首尾空白并转小写。管理员设置的密码至少 12 个字符，UTF-8 最多 72 字节，原样校验，不截断。MySQL 仅保存 BCrypt 哈希。Redis 保存有期限的会话索引和登录限流键，不存密码或原始会话令牌。Cookie 默认 Secure、HttpOnly、SameSite=Strict，限定认证路径。前端只把访问令牌留在内存。

当前浏览器会话固定七天，访问 JWT 五分钟。退出立即撤销会话，已签发的 Bearer JWT 自然到期，不延长；需要即时撤销已签发 JWT、账号停用或密码重置时，按新的管理需求另行设计。实际启用时用可信代理治理来源 IP，避免信任用户自填转发头；应用按连接地址及账号与地址组合限流，不替代网关限流。

## 验证

在独立测试库和 Redis 上验证：无管理员 scope 创建用户被拒、无公开注册、错误凭据不泄漏账号、两实例共享会话、退出撤销会话、H5 无权访问 Admin、刷新仍能读取原对话。真实登录页和会话走入包的 `/chat/`。
