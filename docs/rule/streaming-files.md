# SSE、文件传输与 Excel 导出

新增或修改对应接口时使用本页。响应提交前完成鉴权、资源授权、参数校验和媒体协商，错误按[HTTP 契约](http-api.md)返回。提交后，SSE 可发约定的终止事件，文件传输失败则中止输出，禁止追加 JSON。记录 traceId、结束原因和实际耗时；异步请求计时至完成、断连或超时。

## SSE

以 `200 text/event-stream` 逐条发送 UTF-8 事件并刷新。约定事件类型、载荷、结束条件。需续传时定义事件 ID、保留窗口、去重与游标过期处理，重连校验权限及 `Last-Event-ID` 所属流。Bearer 鉴权使用支持请求头的客户端；浏览器原生 EventSource 无法设置 Authorization，令牌不得写入 URL 或日志。[SSE 规范](https://html.spec.whatwg.org/multipage/server-sent-events.html)

按链路空闲超时设心跳，限制连接数、连接时长和慢客户端队列。连接独占的生产任务在断开、超时或发送失败时取消并释放资源，连接期间不持有长事务。验证首条事件在流结束前到达、断连释放订阅；经网关部署时从网关入口验证，支持续传时覆盖重复和过期游标。

可恢复对话的模型生成和订阅相互独立；断开只释放订阅，不取消生成。停止生成走明确的取消接口或任务自身的停止条件。对话 SSE 仅发送增量和终态通知，最终正文从 HTTP 查询校正。

## 上传与下载

- **上传**：约定 multipart 字段，按允许类型核对扩展名、媒体类型及内容。限制文件数、单文件及总大小，流式输入按实读计量。原名仅展示，服务端生成存储键，隔离可执行内容并按风险扫描。成功后发布文件 ID（201）；需继续处理时返回 202 和查询入口。验证合法文件可取回，拒绝超限或类型不符，失败和取消时清理临时对象。[上传指南](https://cheatsheetseries.owasp.org/cheatsheets/File_Upload_Cheat_Sheet.html)
- **下载**：按文件 ID 重新鉴权并解析存储位置。返回实际媒体类型，使用框架生成 `Content-Disposition: attachment`，清理文件名路径及控制字符，正确编码非 ASCII 名称。仅在准确时设置 Content-Length，分块读写并关闭流。验证越权、中文名、字节一致性及中途失败。承诺断点续传时另测 206、Content-Range 和范围无效的 416。[RFC 6266](https://www.rfc-editor.org/rfc/rfc6266)

## Excel 导出

同步下载 `.xlsx` 使用 `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`。复用查询权限和筛选，显式选列并脱敏。固定排序，定义导出期间数据变更的快照或分页语义。用户输入（含等号开头的文本）按字符串写入，公式仅来自服务端。需保留前导零或完整精度的标识用文本；明确日期、时区、空值。

依据实测内存、磁盘、行数及时限确定同步上限。大批量分批读取，限制内存行数；异步任务返回 202、任务 ID 和查询入口，查询与下载分别鉴权，定义产物有效期。完成、取消或失败均关闭工作簿并清理临时文件。用工作簿读取器核验空结果、授权行列、单元格类型、精度、容量边界和失败清理。[POI 流式工作簿](https://poi.apache.org/components/spreadsheet/how-to.html#sxssf)
