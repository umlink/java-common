# 追踪、日志与审计

- **入口**：[TraceResponseFilter](../../shared/platform-framework/src/main/java/com/example/platform/framework/web/filter/TraceResponseFilter.java) 在安全链前关联请求。有活动 span 时沿用 traceId；否则新建本地关联 ID、设置 MDC，结束时恢复原值。响应头 `X-Trace-Id`、业务 JSON 和日志使用同一 ID。
- **传播**：两端默认新建 trace。启用受信网关继承前，限制直连并清理公网追踪头。仅延续合法 W3C 上下文并创建本地 span；traceId 为 32 位小写十六进制且非全零。下游 HTTP 用已接入追踪的客户端；本地关联 ID 仅用于本次请求。[W3C Trace Context](https://www.w3.org/TR/trace-context/)
- **异步**：提交任务时捕获上下文，执行时恢复，在 finally 恢复线程原 MDC 和追踪作用域。消息头传播上下文，消费端建消费 span；定时任务从入口建 trace。[Spring Boot Tracing](https://docs.spring.io/spring-boot/reference/actuator/tracing.html)
- **访问日志**：默认 ECS JSON。记录方法、路由模板、HTTP 状态、耗时、traceId、可用的 spanId 和实际业务 code。原生响应省略业务码。异步流首次接入时按[流式接口约定](streaming-files.md)记录最终结果。指标标签用路由模板或结果类别。
- **脱敏**：按字段白名单记录，过滤令牌、Cookie、密钥和敏感载荷；限制输入长度并转义换行。提示词、会话和模型输出默认仅记长度、用量或业务引用。按敏感度限定访问和保留期。
- **审计**：由业务记录可信主体、操作、目标、必要变更、结果、时间及 traceId。区分尝试、拒绝和已提交变更；成功审计遵循写用例事务边界，独立于追踪采样与调试日志。

**验证**：输入合法、缺失和非法上下文，按当前信任策略核对响应、日志、下游传播及线程复用后的上下文。用虚构敏感标记检查日志脱敏，原生响应仍可由对应客户端读取。
