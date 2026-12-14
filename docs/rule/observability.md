# 追踪、日志与审计

- **入口**：[TraceResponseFilter](../../backend/shared/platform-framework/src/main/java/com/example/platform/framework/web/filter/TraceResponseFilter.java) 在安全链前关联请求。有活动 span 时沿用 traceId；否则新建本地关联 ID、设置 MDC，结束时恢复原值。响应头 `X-Trace-Id`、业务 JSON 和日志使用同一 ID。
- **传播**：两端默认新建 trace。启用受信网关继承前，限制直连并清理公网追踪头。仅延续合法 W3C 上下文并创建本地 span；traceId 为 32 位小写十六进制且非全零。下游 HTTP 用已接入追踪的客户端；本地关联 ID 仅用于本次请求。[W3C Trace Context](https://www.w3.org/TR/trace-context/)
- **异步**：提交任务时捕获上下文，执行时恢复，在 finally 恢复线程原 MDC 和追踪作用域。消息头传播上下文，消费端建消费 span；定时任务从入口建 trace。[Spring Boot Tracing](https://docs.spring.io/spring-boot/reference/actuator/tracing.html)
- **访问日志**：默认 ECS JSON。记录方法、路由模板、HTTP 状态、耗时、traceId、可用的 spanId 和实际业务 code。正常返回记 `outcome=completed`，包括已处理的错误响应。异常逃出过滤链记 `outcome=aborted` 和异常类型，仅在响应已提交时记录状态，保留原异常并避免记录异常消息。原生响应省略业务码。异步流首次接入时按[流式接口约定](streaming-files.md)记录最终结果。指标标签用路由模板或结果类别。
- **脱敏**：按字段白名单记录，过滤令牌、Cookie、密钥和敏感载荷；限制输入长度并转义换行。提示词、会话和模型输出默认仅记长度、用量或业务引用。按敏感度限定访问和保留期。
- **异常定位**：[ApiExceptionAdvice](../../backend/shared/platform-framework/src/main/java/com/example/platform/framework/web/advice/ApiExceptionAdvice.java) 处理 MVC 5xx 和未知业务异常时，仅记录异常类型、根因类型与根因栈帧，避免异常消息带出 SQL、凭据或请求内容。通过 traceId 和访问日志定位请求。第三方组件自行输出的日志需单独核对。
- **审计**：有业务审计要求时，由业务记录可信主体、操作、目标、必要变更、结果、时间及 traceId。区分尝试、拒绝和已提交变更；成功审计遵循[写用例事务边界](consistency.md#写用例的事务边界)，独立于追踪采样与调试日志。

**验证**：入口改动覆盖合法、缺失和非法追踪头，核对响应与日志的 traceId。修改日志字段时用虚构敏感值检查脱敏。涉及下游调用、异步线程或原生响应时，分别验证传播、线程复用后的清理或客户端读取。
