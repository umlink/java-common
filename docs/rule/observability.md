# 追踪、日志与审计

- **入口。** [TraceResponseFilter](../../backend/src/main/java/com/example/platform/framework/web/filter/TraceResponseFilter.java) 在安全链前关联请求。有活动 span 时沿用 traceId，否则新建本次请求的关联 ID，设置 MDC 并在结束时恢复原值。响应头 `X-Trace-Id`、业务 JSON 和日志使用同一 ID。
- **传播。** [默认配置](../../backend/src/main/resources/platform-web.yml)不采纳入站追踪头，出站传播格式为 W3C。traceId 为 32 位小写十六进制且非全零。若需继承受信网关上下文，先限制直连并清理公网追踪头，只延续合法的 [W3C 上下文](https://www.w3.org/TR/trace-context/)并创建本地 span。
- **跨边界。** 下游传播使用已接入追踪的客户端。异步任务提交时捕获上下文，执行后在 `finally` 恢复原 MDC 和追踪作用域。接入消息时通过消息头传播，消费端建消费 span。定时任务从入口建 trace。[Spring Boot Tracing](https://docs.spring.io/spring-boot/reference/actuator/tracing.html)
- **访问日志。** 默认 ECS JSON。记录方法、路由模板、HTTP 状态、耗时、traceId、可用的 spanId 和实际业务 code。原生响应省略业务码。[异步流](streaming-files.md)在请求结束时记录耗时和结束原因。指标标签用路由模板或结果类别。
- **脱敏。** 按字段白名单记录，过滤令牌、Cookie、密钥和敏感载荷，限制输入长度并转义换行。提示词、会话和模型输出默认仅记长度、用量或业务引用。按敏感度限定访问和保留期。
- **审计。** 有审计要求时，由业务记录可信主体、操作、目标、必要变更、结果、时间及 traceId。区分尝试、拒绝和已提交变更。成功审计遵循[事务边界](consistency.md#写用例的事务边界)，独立于追踪采样与调试日志。

改动追踪入口时覆盖合法、缺失和非法追踪头，核对响应与日志的 traceId。修改日志字段时用虚构敏感值检查脱敏。涉及下游调用、异步线程或原生响应时，分别验证传播、线程复用后的清理或客户端读取。
