# Java Common H5 设计与验收规范

视觉基准为 **shadcn/ui Base Vega + Neutral 浅色主题**。主操作用主题自带的近黑 `primary`，背景保持浅色。组件使用注册表的样式和公开变体；圆角规则集中在全局主题，页面不覆盖控件的色值、圆角、描边、阴影和焦点样式。页面布局只负责对齐、间距、滚动、安全区和移动端触控尺寸。

业务按 [V1.3](../../docs/chat-v1.3.md) 和[用户认证接口](../../docs/h5-user-auth.md)实现。没有业务功能就不画入口：不放附件、语音、搜索、模型切换、假推理、注册、找回密码或第三方登录，也不添加小字说明、脚注和局部接口重试。保留对话本身的重试发送和重新生成。

## 组件与布局

| 区域 | 实现 |
| --- | --- |
| 聊天顶栏 | 标题单行省略；会话、新建使用原版 `Button`。不加磨砂、品牌色或装饰。 |
| 消息区 | 用 [AI Elements Chat](https://ui.shadcn.com/docs/ai-elements/base/chat) 的 `MessageScroller`、`Message`、`Bubble`。用户右侧用原版 `muted`，助手左侧用原版 `ghost`，不另画气泡。 |
| 输入区 | 按 [AI Elements Prompt Input](https://ui.shadcn.com/docs/ai-elements/base/prompt-input) 组合 `InputGroup`、`InputGroupTextarea` 和 `InputGroupButton`，只保留真实的发送、停止或重试发送。底部安全区只补一次，输入区不覆盖消息。 |
| 会话历史 | 窄屏用左侧 [Sheet](https://ui.shadcn.com/docs/components/base/sheet) 的原版遮罩，不推动主页面。默认关闭按钮、外部点击和 Escape 都可关闭，焦点回到触发按钮。宽屏用并列布局。选中会话用 `Button secondary`，其余用 `ghost`；退出登录在侧栏底部。 |
| 登录 | 沿用 [Login Block](https://ui.shadcn.com/blocks/login) 的 `Card`、`Field`、`Input` 和黑色默认 `Button`。只保留用户名、密码、登录与必要错误。密码显隐用 `InputGroupAddon` 的按钮，不自制控件。 |
| 主题 | `src/styles/globals.css` 保留 [Neutral 默认主题](https://ui.shadcn.com/docs/theming) 色值。按钮和单行输入统一 `rounded-full`：等宽高图标按钮是正圆，长按钮与单行输入是胶囊。多行输入区、用户气泡、登录卡片和抽屉外露侧用 `rounded-xl`（由 `--radius: 1.25rem` 派生，默认字号下 28 CSS px），不把内容容器变成椭圆。主要操作保留至少 44 × 44 CSS px 的触控区域。 |

## 交互约束

- **登录**：保留用户名、密码的浏览器自动填充和原生键盘提示。密码默认遮蔽，提交时恢复遮蔽；登录中禁用重复提交，失败只显示一处错误。账号仍由管理员创建。
- **输入**：手机 Enter 换行、选字不发送；桌面保留 Enter 发送和 Shift+Enter 换行。中文组合输入不触发发送。软键盘打开时仍能触达输入、发送和停止。
- **消息**：只在用户停留于实时位置时跟随流式输出；上滑阅读不抢滚动，加载更早的消息保留锚点。用户文本不解析成 HTML，助手 Markdown 禁 HTML、禁自动加载外链图；长字串换行，宽代码在块内滚动。
- **会话**：按 `updatedAt` 转换为设备当地的日历日期，只做「今天 / 7 天内 / 30 天内 / 更早按年月」展示。无偏移的服务端日期按既定 UTC 解释，不猜本地时区。分组不改变服务端排序、分页游标和合并去重；切换仅关闭旧订阅，不取消后台生成。
- **状态**：排队、生成、恢复、停止、失败只在对话的状态区呈现，不做装饰性提示。缺段按快照恢复；心跳、EOF 和 SSE 终态通知不能替代 HTTP 终态正文。重试发送沿用原请求键；符合资格的重新生成另起任务。不自动重跑。

## 验收

- 实际页面检查 320、390、430 和 1024 CSS px：长标题与长正文不撑宽、底部输入不挡最后一条消息、宽屏左右分栏。
- 检查登录、聊天、抽屉截图来自同一套真实构建和测试数据；没有自定义品牌色、渐变、不对称圆角或推移效果。
- 检查抽屉开关与焦点归还、接收消息、中文选字、触屏发送、错误反馈、手动重试和跨实例恢复。发布前另用 iOS Safari、Android Chrome 真机验收键盘开合、横竖屏、安全区和弱网，不以模拟器代替。
