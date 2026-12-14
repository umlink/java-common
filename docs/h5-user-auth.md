# H5 用户与登录

管理员开通 H5 账号，无默认账号或公开注册。H5 页面独立部署，H5 API 和 Admin API 共用一个 Spring Boot JAR，令牌与权限独立。聊天使用 Bearer JWT，登录会话 Cookie 仅供 H5 认证接口使用。

## 启用

1. 使用 `chat,h5-auth`，按[文本对话 API](../README.md#文本对话-api)配置 MySQL、Redis、模型及接纳开关。账号表由 [V3](../backend/src/main/resources/db/migration/user/V3__create_h5_user.sql) 创建。仅开启 `chat` 时仍使用外部 JWKS 验证用户令牌。
2. 各实例共用 `CHAT_JWT_ISSUER`、`CHAT_JWT_AUDIENCE` 和至少 2048 位的 RSA 密钥对。设置 `H5_JWT_PRIVATE_KEY=file:/绝对路径/h5-private.pem`（PKCS#8）与 `H5_JWT_PUBLIC_KEY=file:/绝对路径/h5-public.pem`（SPKI）。密钥由外部挂载，私钥不得写入 Git、JAR 或前端环境变量。
3. 配置管理端 `AGENT_JWT_ISSUER`、`AGENT_JWT_AUDIENCE` 与 `AGENT_JWT_JWK_SET_URI`。建号令牌由管理端身份系统签发，须有 `user.write` 权限。账号密码通过安全渠道交接，不写入示例或日志。
4. 通过同源 HTTPS 访问 `/chat/` 与 API。代理不缓存认证响应或 SSE，限制管理入口和请求体大小。本地 HTTP 测试可设 `H5_ALLOW_INSECURE_LOOPBACK_COOKIE=true`，仅当主机为 `localhost` 或 `127.0.0.1` 且连接来源为 `127.0.0.1` 时使用开发 Cookie。生产保持关闭。

## API

以下均使用 JSON 和项目统一响应。三个 H5 认证接口要求 `Content-Type: application/json` 和 `X-H5-Client: web`，若有 `Sec-Fetch-Site` 则只能为 `same-origin`。不开放跨域访问。

| 默认路径 | 请求与结果 |
| --- | --- |
| `POST /api/user/admin/users` | 管理端 Bearer JWT，提交 `username`、`password`。201 返回用户 ID 与账号，重复账号为 409 |
| `POST /api/user/h5/login` | 提交 `username`、`password`，成功返回 `userId`、`accessToken` 并写入会话 Cookie。账号或密码错误使用相同响应 |
| `POST /api/user/h5/session` | 发送空对象及会话 Cookie，恢复登录并返回新访问令牌。会话失效为 401 |
| `POST /api/user/h5/logout` | 发送空对象及会话 Cookie，撤销服务端会话并清除 Cookie，不取消生成任务 |

- [账号与密码](../backend/src/main/java/com/example/platform/user/service/H5UserService.java)　账号名去首尾空白、转小写后为 3–64 位 ASCII 字母、数字或 `._-`，首字符须为字母或数字。密码至少 12 个 Unicode 码点，不能全为空白，UTF-8 最多 72 字节，原样校验。MySQL 仅保存 BCrypt 哈希。
- [会话](../backend/src/main/java/com/example/platform/user/service/H5SessionService.java)　有效期固定七天。Cookie 默认 Secure、HttpOnly、SameSite=Strict，仅限认证路径。Redis 以令牌摘要索引会话，不保存原始令牌或密码。访问 JWT 有效期五分钟，仅存于前端内存。退出后已签发的 JWT 仍可用至到期。当前不提供即时撤销 JWT、停用账号或重置密码的管理接口。
- **多标签页**　浏览器支持 `BroadcastChannel` 时，登录成功或退出会通知同源、同认证路径的其他标签页清除旧身份和聊天视图，通知不含令牌或正文。无论是否收到通知，页面恢复可见后，首次访问聊天接口前都会重新核对登录会话，身份变化时停止旧请求。
- **登录限流**　每分钟每个连接地址最多 30 次，同一账号与地址组合最多 8 次。超限返回 429。代理需核实来源 IP，勿信任客户端自行填写的转发头，网关另行限流。

## 验证

部署前按[可信代理配置](../frontend/h5/README.md#来源地址与版本切换)核实直接上游。双网关联调分别验证可信入口的两个地址拥有独立 Redis 计数，以及不可信入口提交的转发头不会改变限流地址。

按[双实例联调](../README.md#双实例联调)准备隔离环境、Nginx 和 [H5 静态资源](../frontend/h5/README.md#检查与构建)。仅测登录与聊天时设置 `CHAT_TEST_LOCAL_AUTH=1`，无需 RustFS。脚本核对建号权限、注册拒绝、无效凭据、跨实例恢复、退出撤销、H5 令牌无法访问 Admin，以及 `/chat/`、静态资源和 API 404。验证浏览器跨实例恢复时另按[浏览器准备](chat-enhancements-implementation.md#6-启用与联调)设置 `CHAT_H5_PLAYWRIGHT`。
