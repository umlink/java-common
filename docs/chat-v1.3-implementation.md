# 对话推流 V1.3 后端实现与验收记录

2026-12-12 · `feat/agent-streaming`

[技术方案 V1.3](chat-v1.3.md)是需求与验收基线。本文记录后端工作副本的实现和实测结果，不替代方案，也不是上线通过报告。后端补丁涉及 39 个文件；本次文档提交不包含源码或补丁。

## 实现范围

| 位置 | 实现 |
| --- | --- |
| `src/main/java/com/example/platform/chat/` | 会话与历史分页、任务受理及幂等、单会话单活、租约、收尾与回收、上下文组装、模型流处理、Redis 增量与资源限制 |
| `src/main/java/com/example/platform/h5/` | 用户端 JWT、HTTP 接口和 SSE。默认 API 根路径为 `/api/chat/h5`，JSON 沿用 `ApiResponse` 的 `traceId` 关联请求 |
| `src/main/resources/application-chat.yml`、`mybatis/chat/ChatMapper.xml` | 按 `chat` profile 装配配置、MySQL 和 Redis；不改变默认 profile 的无中间件启动方式 |
| `src/main/resources/db/migration/chat/V2__create_chat_tables.sql` | 新增 `chat_session`、`chat_message`、`chat_run`，复用 Flyway，不改已有 Agent V1 迁移 |
| `src/test/java/com/example/platform/{chat,h5}/`、`src/test/scripts/chat_v13_smoke.py` | 自动回归和双实例冒烟。用临时 JWKS、测试账号和可控假模型，不调用真实供应商 |

同一套 Spring Boot 应用可部署多副本，无需粘性会话。未新增前端页面、独立 Worker、MQ 或 Maven 依赖。

## 联调契约

- 首次提交返回 `202`；同键同参返回原任务（`200`），同键异参或会话已有活跃任务返回对应的 `409`。排队上限为 30 秒。运行中连接断开不取消生成。
- 续读发送已应用的十进制 `Last-Event-ID`。SSE 只发 `delta` 和不带 `id` 的 `terminal`。终态、缺段与重连通过 `GET /runs/{id}` 核对正文；EOF 和心跳不代表完成。
- Redis 写失败时，合法生成者把已编号正文、序号和 `SNAPSHOT_ONLY` 一并写入 MySQL。已降级且活跃的任务订阅返回 `204`；已终结的任务先返回终态通知。
- 显式取消保留最后已提交的内容，不自动重新生成。符合重试条件时，使用新请求键创建任务、复用原用户消息。
- 不存在或不归属当前用户的会话、任务返回 `404`。新生成默认要求 Redis 接纳开关 `<namespace>:chat:v13:admission` 为 `OPEN`；该开关不能替代网关或供应商的硬费用上限。

## 已验证

| 检查 | 结果 |
| --- | --- |
| 单体基线 `sh ./mvnw clean verify` | 37 项通过 |
| 后端 `sh ./mvnw -Pmysql-it clean verify` | 通过 58 项，其中常规回归 48 项、MySQL 集成 10 项；0 失败、0 跳过 |
| 两份实际 JAR + MySQL 8.4.13 + Redis 7.4.2 + 假模型 | 同键并发只受理一次；异参和会话忙返回 409；越权查任务和订阅返回 404；换实例续读，终态正文以主库为准；取消保留已保存前缀，手动重试复用原问题 |
| 隔离 Redis 拒写 | 在途生成降级为 `SNAPSHOT_ONLY`，完整正文通过 HTTP 可读；活跃任务返回 204，终态通知不带 SSE ID |
| 已有 Agent 数据库升级 | 旧 V1 记录与迁移校验值保留；新增三张对话表；`agent,chat` 和反向 profile 排列均通过启动检查 |

复跑双实例冒烟时，使用专用 MySQL 测试库和 Redis，设置 `AGENT_TEST_DB_URL`、`AGENT_TEST_DB_USERNAME`、`AGENT_TEST_DB_PASSWORD`、`CHAT_TEST_REDIS_PORT`：

```sh
sh ./mvnw -Pmysql-it clean verify
python3 src/test/scripts/chat_v13_smoke.py target/java-common-0.1.0-SNAPSHOT.jar
```

## 上线前待验收

- 对照 [T01–T11](chat-v1.3.md#验证正常链路重连与单实例故障) 和 [T12–T19](chat-v1.3.md#验证并发边界与基础设施故障) 逐项补齐故障注入。双实例冒烟、Redis 拒写和库升级通过，不等于 T01–T19 全部通过。
- 演练 MySQL 切主和复制落后、Redis 切换及集中降级；测量 RPO、RTO 和慢连接下的资源回落。
- 用实际网关和模型供应商验证 SSE 缓冲、写超时、首段延迟、结束信号、取消行为及费用硬限额。真实浏览器聊天页面不在本次后端实现范围内。
