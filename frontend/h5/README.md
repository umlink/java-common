# Java Common H5

用户端使用 React、TypeScript、Vite、Tailwind CSS 和 shadcn/ui（[第三方许可](THIRD_PARTY_NOTICES.md)）。按 [H5 用户与登录](../../docs/h5-user-auth.md)启用后端 `chat,h5-auth` 并由管理员开通账号。交互见[设计规范](design.md)，开发和验收遵循[前端通用规范](../AGENTS.md)和 [H5 专项规范](AGENTS.md)。

## 浏览器兼容

移动端最低适配目标为 iOS Safari 16.4 和 Android Chrome 111，与当前 Vite 构建目标对齐。缺少 `AbortSignal.any()` 时，[请求层](src/api/http.ts)在本地合并取消信号，保留请求超时、上传取消和 SSE 断开行为。发布前按[真机验收](AGENTS.md#验收)核对目标版本。

## 本地开发

使用 Node.js 22.18+（22.x）或 24+，在 `frontend/h5/` 执行。

```sh
npm ci
npm run dev
```

打开 `http://localhost:5173/`。Vite 默认将 `/api/chat/h5/**` 和 `/api/user/h5/**` 代理到 `http://127.0.0.1:8080`。可在启动前设置 `H5_DEV_API_TARGET`。本地自签文件服务见[附件存储](../../docs/chat-storage.md)。前端配置不放凭证。

后端使用自定义路径时，启动 Vite 前同步设置 `PLATFORM_API_PREFIX`、`PLATFORM_API_MODULES_CHAT` 和 `PLATFORM_API_MODULES_USER` 中已修改的值。页面请求与开发代理使用相同路径。生产网关和后端共用这些路径配置。

## 检查与构建

在 `frontend/h5/` 安装依赖后，代码变更运行以下检查。

```sh
npm run lint
npm test
npm run build
```

- `build` 已包含类型检查，生成 `dist/`。只查类型可用 `npm run typecheck`。需要预览时执行 `npm run preview`，生产与预览基址均为 `/chat/`。
## 独立部署

在仓库根目录执行 `docker build -f frontend/h5/Dockerfile -t java-common-h5 .`。通过 `API_UPSTREAM` 指定后端主机和端口，默认 `app:8080`。镜像使用 Docker 内置 DNS，非 Docker 环境须相应调整解析器。使用 [Compose](../../deploy/compose.yaml) 时从 `deploy/` 执行 `docker compose up -d --build --no-deps h5`。生产通过可信 HTTPS 入口访问 `/chat/`。

入口 HTML 不缓存，带哈希的静态资源长期缓存。发布静态资源时先上传新资源再切换入口，保留旧资源供已打开的页面加载。部署到其他静态服务时，默认路径可直接使用 `dist/`。自定义路径可使用[入口脚本](../../deploy/nginx/15-h5-routes.sh)，指定 `H5_TEMPLATE` 和不同的输出文件 `H5_INDEX`，同时提供上述三个路径变量。代理只转发这两个 H5 API，保持原路径、Cookie 和 Bearer 请求头，不缓冲 SSE，不把 API 404 替换成 HTML。

### 来源地址与版本切换

- `H5_TRUSTED_PROXY` 默认为空。仅当入口由受控代理独占时，填入容器实际看到的直接上游 IP，不含端口或网段。外层代理应覆盖来访的 `X-Forwarded-For`，只写入核实过的客户端 IP。H5 再将确认后的地址发给后端。禁止其他客户端通过同一受信地址直连。变更后用两个来源核对[登录限流](../../docs/h5-user-auth.md#验证)。
- Compose 的 `h5-assets` 卷在 `/var/lib/h5` 保存当前和上一版静态资源。首次填充后，每次切换构建先复制资源，再启动 Nginx。同一构建重启保留上一版。单独运行容器也应挂载这个专用卷，同一个卷只由一个发布实例写入。多副本滚动发布使用统一的静态资源服务。
- 验收时打开登录页，切换版本后再登录，确认旧的 ChatPage 脚本仍返回 200。超过保留范围或加载失败时，用户可刷新页面恢复登录会话。刷新不会自动重新提交生成请求。

## 浏览器联调

按[双实例联调](../../README.md#双实例联调)和[浏览器准备](../../docs/chat-enhancements-implementation.md#6-启用与联调)配置隔离环境及 `CHAT_H5_PLAYWRIGHT`。构建两端并安装 Nginx 后，在 `backend/` 运行以下命令，两项采样开关均可省略。

```sh
CHAT_TEST_SCROLL=1 CHAT_TEST_RENDER=1 sh src/test/scripts/verify_chat.sh target/java-common-0.1.0-SNAPSHOT.jar
```

- `CHAT_TEST_SCROLL` 用 [80 条历史消息](../../backend/src/test/scripts/h5_stream_display.mjs)检查前插偏移、滚动帧间隔和正文挂载数。
- `CHAT_TEST_RENDER` 用[可控 SSE 回放](../../backend/src/test/scripts/h5_reply_rendering.mjs)输出 `Reply sample`，比较不同动画设置与换行格式下从投递到 DOM 更新的耗时。其他检查见[消息展示与验收](../../docs/chat-message-rendering-plan.md#验证入口)。
