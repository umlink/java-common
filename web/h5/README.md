# Java Common H5

用户端使用 React、TypeScript、Vite、Tailwind CSS 和 shadcn/ui（[第三方许可](THIRD_PARTY_NOTICES.md)）。按 [H5 用户与登录](../../docs/h5-user-auth.md)启用后端 `chat,h5-auth` 并由管理员开通账号。交互见[设计规范](design.md)，开发和验收遵循[前端通用规范](../AGENTS.md)和 [H5 专项规范](AGENTS.md)。

## 本地开发

使用 Node.js 22.18+（22.x）或 24+，在 `web/h5/` 执行。

```sh
npm ci
npm run dev
```

打开 `http://localhost:5173/`。Vite 默认将 `/api/chat/h5/**` 和 `/api/user/h5/**` 代理到 `http://127.0.0.1:8080`。可在启动前设置 `H5_DEV_API_TARGET`。本地自签文件服务见[附件存储](../../docs/chat-storage.md)。前端配置不放凭证。

后端使用自定义路径时，启动 Vite 前同步设置 `PLATFORM_API_PREFIX`、`PLATFORM_API_MODULES_CHAT` 和 `PLATFORM_API_MODULES_USER` 中已修改的值。页面请求与开发代理使用相同路径。打包后的 JAR 直接使用服务端[路由配置](../../docs/rule/http-api.md#路由与拦截)。

## 检查与构建

```sh
npm run typecheck
npm run lint
npm test
npm run build
npm run preview
```

`build` 包含类型检查，生成 `dist/`，生产资源和预览入口以 `/chat/` 为基址。使用 JDK 21 和 Maven Wrapper 时，`npm run package:jar` 先构建 H5，再以 `h5-web` profile 执行 `clean verify`，把资源打入 Spring Boot JAR 的 `static/chat/`。按[整包说明](../../README.md#h5-用户端)启动，无需 Node 生产服务。默认 Java 构建和 Docker 镜像仅含后端。

## 浏览器联调

按[双实例联调](../../README.md#双实例联调)和[浏览器准备](../../docs/chat-enhancements-implementation.md#6-启用与联调)配置隔离环境及 `CHAT_H5_PLAYWRIGHT`。在仓库根目录运行以下命令，两项采样开关均可省略。

```sh
CHAT_TEST_SCROLL=1 CHAT_TEST_RENDER=1 sh src/test/scripts/verify_chat.sh target/java-common-0.1.0-SNAPSHOT.jar
```

- `CHAT_TEST_SCROLL` 用 [80 条历史消息](../../src/test/scripts/h5_stream_display.mjs)检查前插偏移、滚动帧间隔和正文挂载数。
- `CHAT_TEST_RENDER` 用[可控 SSE 回放](../../src/test/scripts/h5_reply_rendering.mjs)输出 `Reply sample`，比较不同动画设置与换行格式下从投递到 DOM 更新的耗时。其他检查见[消息展示与验收](../../docs/chat-message-rendering-plan.md#验证入口)。
