# SSE、文件传输与 Excel 导出

新增或修改对应接口时使用本页。响应提交前完成鉴权、资源授权、参数校验和媒体协商，错误按[HTTP 契约](http-api.md)返回。提交后，SSE 可发约定的终止事件，文件传输失败则中止输出，禁止追加 JSON。记录 traceId、结束原因和实际耗时；异步请求计时至完成、断连或超时。

## SSE

- **传输。** 用 `200 text/event-stream` 发送 UTF-8 事件并逐条刷新。约定事件类型、载荷、结束条件及续传窗口。Bearer 鉴权用支持请求头的客户端，令牌不得写入 URL 或日志。[SSE 规范](https://html.spec.whatwg.org/multipage/server-sent-events.html)
- **对话续读。** [每次订阅](../../backend/src/main/java/com/example/platform/h5/stream/ChatStream.java)按认证主体和路径中的任务 ID 校验归属。`Last-Event-ID` 只表示该任务已应用的十进制增量序号，缺省从 0 开始。客户端按[恢复规则](../chat-v1.3.md#按任务和版本合并数据终态优先)去重、处理缺段并从 HTTP 快照校正终态。
- **资源。** 按链路空闲超时设心跳，限制连接数、连接时长和慢客户端队列，不持有长事务。断开、超时或发送失败时释放连接资源，仅取消连接独占的任务。对话断开只释放订阅，停止生成走取消接口或任务自身的停止条件。
- **验证。** 检查首条事件在流结束前到达、断连释放订阅、重复及过期游标处理。经网关部署时从网关入口验证。

## 上传与下载

- **上传。** 约定 multipart 字段，按允许类型核对扩展名、媒体类型及内容。限制文件数、单文件及总大小，流式输入按实读计量。原名仅展示，服务端生成存储键，隔离可执行内容并按风险扫描。成功返回 201 和文件 ID，需继续处理时返回 202 和查询入口。验证合法文件可取回，拒绝超限或类型不符，失败和取消时清理临时对象。[上传指南](https://cheatsheetseries.owasp.org/cheatsheets/File_Upload_Cheat_Sheet.html)
- **下载。** 按文件 ID 重新鉴权并解析存储位置。返回实际媒体类型，清理文件名路径及控制字符，正确编码非 ASCII 名称。验证越权、中文名、字节一致性及中途失败。承诺断点续传时另测 206、Content-Range 和范围无效的 416。[RFC 6266](https://www.rfc-editor.org/rfc/rfc6266)
  - 应用直接传输时，用框架生成 `Content-Disposition: attachment`。仅在准确时设置 Content-Length，分块读写并关闭流。
  - [聊天附件](../chat-storage.md)由应用按用途签发短期地址，对象存储返回文件。签发时鉴权，下载用途指定 attachment。已签地址在有效期内可由持有者使用，要求即时撤权时不启用直链。

## Excel 导出

仅接入 `.xlsx` 导出时适用。同步下载用 `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`。复用查询权限、筛选和稳定排序，明确快照或分页语义，显式选列并脱敏。用户输入和需保留精度或前导零的标识按文本写入，公式仅来自服务端。

按实测资源和时限设置上限，大批量分批读取。异步任务返回 202、任务 ID 和查询入口，查询和下载分别鉴权，限定产物有效期。所有退出路径关闭工作簿并清理临时文件。回读核对授权行列、空结果、类型、日期与时区、精度和容量边界，验证失败清理。[POI 流式工作簿](https://poi.apache.org/components/spreadsheet/how-to.html#sxssf)
