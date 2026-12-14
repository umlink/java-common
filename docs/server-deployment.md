# 服务器部署与维护

以下记录对应前后端合包的历史部署。当前分支采用[前后端独立部署](../README.md#docker-部署)，尚未在该服务器切换。

本次部署于 2026-12-13，入口为 `http://101.34.52.229:8088/chat/`，根路径自动跳转。服务器为 x86_64，Docker Compose 项目名 `java-common`，工作目录 `/opt/java-common`。SpecFlow 保持原容器、镜像、网络、端口和数据配置。

## 服务与持久化

| 服务 | 位置或端口 | 内存上限 |
| --- | --- | --- |
| HTTP 网关 | 公网 8088 | 48 MiB |
| Spring Boot 与 H5 | 回环 18088 | 768 MiB，Java 堆上限 512 MiB |
| MySQL 8.4 | 回环 33385，`data/mysql` | 512 MiB |
| Redis 7.4 | 回环 36380，`data/redis`，AOF | 96 MiB |
| RustFS 1.0.7 | 回环 19000，`data/rustfs` | 384 MiB |

配置位于 `config/`，JAR 位于 `releases/current.jar`，Compose 与网关配置分别为 `compose.yaml`、`nginx.conf`。所有服务设置 `restart: unless-stopped`，服务器 Docker 已启用开机启动。应用按 UID 10001 运行，仅挂载 JAR 与 H5 签名密钥。数据库、缓存和存储不开放公网端口。

凭据文件与备份仅供 root 读取。应用私钥归 UID 10001 所有，权限 0400。保留原有 H5 签名密钥、issuer 和用户 ID，使原账号继续读取其历史。Redis 使用独立的 `java-common-server` 命名空间，新环境重新登录。

## 本次 HTTP 配置

本次按用户要求使用明文 HTTP，密码、令牌和附件传输不具备 TLS 加密。项目默认的 HTTPS 配置保持有效。

- 应用只监听回环地址。网关转发认证请求时使用 `Host: localhost`，不接收客户端转发地址头。显式开启已有 `h5-auth.allow-insecure-loopback-cookie`，由应用签发 HttpOnly、SameSite=Strict 的开发 Cookie。来源地址限流按回环网关地址统计。管理接口不对公网转发。
- 私有附件通过同一 8088 网关访问。`chat.catalog.storage.domain` 设置为实际 HTTP 入口，并显式开启 `chat.catalog.storage.allow-insecure-http`。该选项默认关闭，仅允许配置的浏览器域使用 HTTP，内部存储地址的校验不变。
- 前端仅将同源附件地址转为相对路径，保留签名查询串，拒绝外站 HTTP 附件。网关保留签名 Host、对象路径和查询串，访问对象时不传登录 Cookie 或 Bearer 令牌。没有有效 S3 签名仍无法读取对象。
- HTTP 页面使用 `crypto.getRandomValues` 生成 128 位请求键，支持发送、原键重试和压缩请求。浏览器未开放剪贴板接口时，沿用页面的手动复制提示。

演示登录账号由本次受控部署脚本按用户要求初始化，数据库仅保存 BCrypt 哈希。应用日常建号接口仍执行原有密码长度规则。凭据不写入本文。

切换 HTTPS 时先部署证书与 HTTPS 网关，再更新存储签名域并关闭上述两个 HTTP 开关，复验登录恢复、附件签名和 SSE。

## 数据迁移与旧服务备份

迁移快照包含 `java_common_dev` 与 `java_common_dev_config`，前者含 6 个会话、41 条消息、10 条附件记录。私有存储的 14 个对象共 614,668 字节，迁移前后逐项比较对象键、长度和 SHA-256。已有账号、模型登记、消息、摘要及附件归属保留，新增账号使用独立的会话归属。验收对话另行新增。

| 已清理项目 | 备份目录 | 内容 |
| --- | --- | --- |
| AgentCenter | `/opt/backups/agentcenter-20261213` | PostgreSQL 逻辑导出、停机文件快照、容器与镜像清单、网关配置、预览容器文件系统、原项目目录 |
| DataPilot | `/opt/backups/datapilot-20261213` | PostgreSQL 逻辑导出、三个停机数据卷、Compose 配置及容器清单 |

两套备份的压缩文件均检查完整性并生成 `SHA256SUMS`，完成后才删除各自容器和专属网络。DataPilot 的原卷已清理。旧镜像保留供恢复，不运行旧服务。AgentCenter 旧预览容器的临时绑定目录已不存在，因此保全了容器配置与可导出的文件系统。还原时使用备份的原始路径，原项目目录中的绝对软链接不能直接从备份路径启动。

恢复旧项目须先安排端口与资源，使用对应项目备份单独恢复。禁止操作 SpecFlow 或执行全机 Docker 清理。

## 日常操作

在服务器执行以下命令。

```sh
cd /opt/java-common
docker compose ps
docker compose logs --tail=100 app gateway
docker compose restart app
curl -fsS http://127.0.0.1:18088/actuator/health/readiness
```

升级到独立部署前，保留当前 JAR、网关配置、数据库和对象存储备份。按[部署说明](../README.md#docker-部署)分别构建 H5 和 API，在新入口核对同源登录、SSE、附件签名和权限，再切换流量。回滚时恢复对应的入口和构建产物。

服务器内核为 3.10。本次使用已验证的 Temurin 21 Jammy 与 Nginx 1.27.5 Bookworm 镜像；更新基础镜像时先核对内核兼容性。跨架构传镜像须用 `docker save --platform linux/amd64` 单独导出并在服务器核对架构，避免多平台归档被旧 Docker 选成 ARM 镜像。

## 本次验证

前端 32 项测试、类型检查、lint 与生产构建通过。根目录 `sh ./mvnw -B -ntp -Ph5-web,mysql-it clean verify` 通过 105 项后端单元测试和 10 项隔离 MySQL 集成测试，双实例浏览器联调通过。

公网验证包括新账号登录、Cookie 恢复、退出撤销、真实 DeepSeek 附件对话、SSE 增量与终态、新附件字节一致性、迁移附件下载、无签名拒绝及跨账号拒绝。Chrome 390 × 844 视口实际上传文本附件并发送，确认请求包含附件 ID，模型返回预设标记。模拟结果不计入 iOS 或 Android 真机验收。

应用重启后复验原 Cookie 会话仍可恢复，新上传附件字节仍一致；原账号的 2 张图片缩略图读取通过。SpecFlow 的容器 ID、镜像与启动时间与操作前一致，入口持续返回 HTTP 200。
