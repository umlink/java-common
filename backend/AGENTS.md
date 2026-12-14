# 后端开发

继承[仓库规范](../AGENTS.md)。在本目录执行 Maven Wrapper，JDK 21 为验证基线。独立构建 JAR，页面与静态资源由 H5 发布。

- 按[模块与目录](../docs/rule/modules.md)确定代码归属。HTTP 处理留在访问端，业务用例默认使用具体类，外部协议留在适配实现。
- 业务层通过 ObjectStorage 读写私有附件。仅存储实现依赖 S3 SDK。Redis Stream ID 留在事件存储内部，SSE 使用业务序号。
- 同一规则由一处负责。保持事务、幂等键、资源授权和配额，禁止对不确定结果重复调用可能计费的模型。
- 修改业务接口时按 [HTTP 契约](../docs/rule/http-api.md)复用成功响应、错误映射和文档推导。参数传递、条件写入及测试边界见 [Java 编码规范](../docs/rule/java-coding.md#实现与验证)。
- 改包同步测试和文档链接。涉及生成、订阅、恢复时使用[双实例联调](../README.md#双实例联调)，涉及附件时使用[私有存储验证](../docs/chat-storage.md)。
