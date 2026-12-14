# 聊天附件私有存储

文件服务依赖 [ObjectStorage](../backend/src/main/java/com/example/platform/chat/storage/ObjectStorage.java)，负责资源归属和生命周期。默认实现 [S3ObjectStorage](../backend/src/main/java/com/example/platform/chat/storage/S3ObjectStorage.java) 使用 AWS SDK for Java 2.x，各实例共享同一个 S3 私有桶。未配置 `chat.catalog.storage` 时，文字聊天仍可用，附件和生图关闭。

同一路径下 `prefix` 与 `timeout` 属于通用文件配置。配置 `bucket` 时启用 S3 并由 [S3Settings](../backend/src/main/java/com/example/platform/chat/storage/S3Settings.java) 校验连接参数。替换实现时移除 S3 专属字段，保留通用配置并提供唯一的 `ObjectStorage` Bean。原件与预览部分写入失败时保留暂存记录，清理须可重复执行，签名不得超过五分钟或草稿剩余时间。

## 1. 启动单机 RustFS

[Compose 扩展](../deploy/compose.rustfs.yaml)固定 RustFS 1.0.7 及镜像摘要，使用命名卷 `rustfs-data`。S3 API 和控制台分别只绑定宿主机回环地址的 9000 和 9001 端口。

通过部署环境或 `deploy/` 目录的 `.env` 设置 `RUSTFS_ACCESS_KEY` 和 `RUSTFS_SECRET_KEY`，分别用 `openssl rand -hex 16` 生成随机值。本地文件权限设为 600，勿提交。管理凭证仅供 RustFS 使用。在 `deploy/` 目录运行本文的 Compose 命令。

```sh
docker compose -f compose.yaml -f compose.rustfs.yaml config --quiet
docker compose -f compose.yaml -f compose.rustfs.yaml up -d rustfs
curl -fsS http://127.0.0.1:9000/health
```

在宿主机打开 `http://127.0.0.1:9001`，远程运维使用 SSH 隧道。创建 `us-east-1` 私有桶 `chat-files`，禁止匿名读写。为应用创建独立身份，仅授权所需对象。各环境分桶或隔离前缀，桶名和前缀须与代理及应用配置一致。

仅上传时只配置 `uploads/` 权限与代理。[文生图](chat-image-generation-plan.md)还需 `generated/` 权限和文件域名只读路由，停用后保留历史文件读取。以下示例包含两种用途。

```json
{
  "Version": "2012-10-17",
  "Statement": [{
    "Effect": "Allow",
    "Action": ["s3:GetObject", "s3:PutObject", "s3:DeleteObject"],
    "Resource": [
      "arn:aws:s3:::chat-files/chat/uploads/*",
      "arn:aws:s3:::chat-files/chat/generated/*"
    ]
  }]
}
```

## 2. 区分内部读写地址与浏览器签名地址

- `endpoint` 供服务端读写。示例 `http://rustfs:9000` 仅用于同一宿主机受信 Compose 网络。跨主机使用 HTTPS。本机直接运行 JAR 可用 `http://127.0.0.1:9000`。
- `domain` 为浏览器可达的独立 HTTPS 文件域名，例如 `https://files.example.com`。使用路径式 S3 地址，应用会追加桶名和对象键。两个地址必须访问同一存储，不带桶名、路径前缀、查询串或账号。
- 文件域名仅开放业务对象的 GET。保持签名时的 Host、原始路径和查询串，不重写、不缓存，不记录完整请求目标。控制台、管理 API 和上传均不对外转发。以下为宿主机 Nginx 独立 HTTPS 虚拟主机内的示例。

```nginx
location ~ ^/chat-files/chat/(uploads|generated)/ {
    if ($request_method != GET) { return 403; }
    access_log off;
    proxy_cache off;
    proxy_set_header Host $http_host;
    proxy_set_header Cookie "";
    proxy_set_header Authorization "";
    proxy_pass http://127.0.0.1:9000;
}
location / { return 404; }
```

在反向代理、错误日志与链路采集端一并屏蔽签名参数。保持实例、代理与存储时钟同步。H5 如启用了 CSP，`img-src` 需要允许文件域名。

本机开发若使用 `https://localhost:9443` 和自签证书，可在 `frontend/h5/.env` 写入 `H5_DEV_FILES_CERT=/本机路径/localhost.crt`，只提供公开证书。Vite 只为本机开发转发 `/chat-files/chat/uploads/` 与 `/chat-files/chat/generated/` 下的签名 GET，使用该证书验证上游，去除 Cookie 和 Authorization。生产构建仍使用独立 HTTPS 文件域名。预览失败可点击占位图重载，原件下载单独申请地址。

## 3. 启用应用

按[示例](../backend/config/application.example.yml)在 `config/application.yml` 中配置 `chat.catalog.storage`。[基础 Compose](../deploy/compose.yaml) 挂载 `../backend/config`，扩展只向应用传入下列存储变量。另行配置 [MySQL、Redis、认证、模型与接纳开关](../README.md#文本对话-api)，应用依赖的其他环境变量须显式注入容器。

| 变量 | 值 |
| --- | --- |
| `CHAT_S3_DOMAIN` | 上述浏览器 HTTPS 地址 |
| `CHAT_S3_KEY_ID` | 应用身份 Access Key |
| `CHAT_S3_SECRET` | 应用身份 Secret Key |

```sh
docker compose -f compose.yaml -f compose.rustfs.yaml up -d --build
docker compose -f compose.yaml -f compose.rustfs.yaml ps
```

基础 Dockerfile 构建后端。H5 按 [H5 部署说明](../README.md#h5-用户端)独立发布。按[模型登记流程](chat-enhancements-implementation.md#6-启用与联调)开放输入能力，核对[上传限制与文件外发范围](chat-enhancements-implementation.md#4-文件与资源)。

## 4. 验收、备份与切换

- 本人可在同一会话预览图片、下载或再次引用附件。其他账号申请地址返回 404，移除签名后原件不可读。[签名](../backend/src/main/java/com/example/platform/chat/storage/S3ObjectStorage.java)最多有效 300 秒，且不超过草稿剩余期限。逻辑删除会话后无法再申请地址，已签链接仍可用至到期。要求即时撤权时不启用直链。
- 示例前缀下原件键为 `chat/uploads/{uuid}` 或 `chat/generated/{uuid}`。图片另存最长边不超过 640 像素的 PNG，键为原件键加 `.preview.png`。预览不替代上游输入或下载原件。
- 未绑定草稿和暂存文件 24 小时过期，清理任务先删除对象再移除记录，失败后重试。会话逻辑删除仍保留已绑定文件，勿给两个前缀设置统一到期删除规则。
- 检查重启后原件仍可读取。单机单卷没有高可用保证。备份 MySQL 及对应私有对象至独立故障域，定期恢复抽检。禁止在保留数据的环境使用 `down -v`。监控磁盘余量及清理失败日志。
- 已有阿里云 OSS 数据时，先暂停上传和附件发送，等待在途任务完成并停旧实例。保留数据库记录，按原对象键复制原件并为图片补齐上述缩略图，核对数量与校验和，再统一切换实例。未使用过附件时可跳过。没有自动搬迁或双写。需回退时先停写并核对切换后的新增数据，避免出现数据库引用缺失。

参考 [RustFS Docker 部署](https://docs.rustfs.com/en/installation/container/docker) 和 [AWS Java SDK 预签名](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/examples-s3-presign.html)。

经明确授权采用 HTTP 同源网关时，需显式启用 `chat.catalog.storage.allow-insecure-http`，默认关闭。配置与验证见[服务器部署](server-deployment.md#本次-http-配置)。
