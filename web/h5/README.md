# Java Common H5

用户端 H5 工程：管理员通过后端开通账号，H5 提供登录、会话历史与 V1.3 对话。启动后端的 `chat,h5-auth` profiles；配置见 [H5 用户与登录](../../docs/h5-user-auth.md)。

使用 Node.js 22.18+（22.x）或 24+。在 `web/h5/` 下执行：

```sh
npm ci
npm run dev
```

Vite 默认从 `http://localhost:5173/` 打开；本地 JSON 与 SSE 接口使用同源 `/api/chat/h5/**` 与 `/api/user/h5/**`，代理到 `http://127.0.0.1:8080`。需要更换代理目标时，在启动 Vite 前设置 `H5_DEV_API_TARGET`。不要在前端配置里放凭证。

```sh
npm run lint
npm test
npm run build
npm run preview
```

生产构建的静态资源以 `/chat/` 为基址，Vite preview 也从 `/chat/` 访问。单独运行 `build` 只生成本应用的 `dist/`。

整包发布（需要 JDK 21 和 Maven Wrapper）：

```sh
npm run package:jar
```

此命令先构建 H5，再用 Maven `h5-web` profile 构建根目录 JAR。纯 Java 构建和现有默认 Docker 镜像仍保留后端模式，不需要 Node。启动整包时启用 `chat,h5-auth`，从 `/chat/` 访问。

- [通用前端开发规范](../AGENTS.md)
- [H5 专项开发规范](AGENTS.md)
- [H5 设计规范](design.md)
- [模型、附件与思考档位](../../docs/chat-enhancements-implementation.md)
- [V1.3 H5 技术实施方案](../../docs/chat-v1.3-h5-implementation.md)
