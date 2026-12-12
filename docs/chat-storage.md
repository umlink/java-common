# 聊天附件私有存储

应用使用 AWS SDK for Java 2.x 的 S3 客户端。各实例共享一个私有桶，沿用现有附件表、鉴权与 H5 接口。未启用 `chat.catalog.storage` 时，原有纯文本聊天不依赖存储服务。

## 1. 启动单机 RustFS

[Compose 扩展](../compose.rustfs.yaml)固定 RustFS 1.0.7 及镜像摘要。使用命名卷 `rustfs-data`。S3 API 和控制台分别只绑定宿主机回环地址的 9000 和 9001 端口。基础 [compose.yaml](../compose.yaml) 保持独立可用。

在仓库根目录通过部署环境或本地 `.env` 设置 `RUSTFS_ACCESS_KEY` 和 `RUSTFS_SECRET_KEY`。为两者分别生成独立随机值，例如运行两次 `openssl rand -hex 16`。本地文件权限设为 600，勿提交。不要将管理凭证交给应用。以下命令假设已配置 Docker Compose。

```sh
docker compose -f compose.yaml -f compose.rustfs.yaml config --quiet
docker compose -f compose.yaml -f compose.rustfs.yaml up -d rustfs
curl -fsS http://127.0.0.1:9000/health
```

在宿主机打开 `http://127.0.0.1:9001`，远程运维使用 SSH 隧道。创建私有桶 `chat-files`，禁止匿名读写，使用 `us-east-1`。创建独立应用身份并仅授予以下对象权限。多环境分别建桶或隔离前缀。若改桶名或前缀，同步修改权限、代理路径和应用配置。下例同时开放上传与[单张文生图](chat-image-generation-plan.md)所需前缀。仅上传的部署保留原 uploads 权限和代理即可。已有上传服务启用生图前须同时补齐 generated 的应用权限和文件域名只读路由，停用生图后保留历史文件读取。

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
    limit_except GET { deny all; }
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

本机开发若使用 `https://localhost:9443` 和自签证书，可在 `web/h5/.env` 写入 `H5_DEV_FILES_CERT=/本机路径/localhost.crt`，只提供公开证书。Vite 只为本机开发转发 `/chat-files/chat/uploads/` 与 `/chat-files/chat/generated/` 下的签名 GET，使用该证书验证上游，去除 Cookie 和 Authorization。生产构建仍使用独立 HTTPS 文件域名。预览失败可点击占位图重载，原件下载单独申请地址。

## 3. 启用应用

按[示例](../config/application.example.yml)在本地 `config/application.yml` 中开启 `chat.catalog.storage`。保留已有 MySQL、Redis、认证、模型和准入设置。向 Compose 提供三项环境变量，扩展文件只将这三项存储参数传给应用。

| 变量 | 值 |
| --- | --- |
| `CHAT_S3_DOMAIN` | 上述浏览器 HTTPS 地址 |
| `CHAT_S3_KEY_ID` | 应用身份 Access Key |
| `CHAT_S3_SECRET` | 应用身份 Secret Key |

```sh
docker compose -f compose.yaml -f compose.rustfs.yaml up -d --build
docker compose -f compose.yaml -f compose.rustfs.yaml ps
```

基础 Dockerfile 构建后端。H5 可独立部署或按 [H5 整包说明](../README.md#h5-用户端)运行。按[模型登记流程](chat-enhancements-implementation.md#6-启用与联调)开放图片或文本附件。文件上传经应用鉴权，网关为单个 multipart 请求预留 6 MiB。模型调用仍会将本轮指定材料交给所选接收方。

## 4. 验收、备份与切换

- 用两个账号测试。本人可预览、下载和再次引用，其他账号申请地址返回 404。移除签名后原件不可读。URL 有效期最多 300 秒，且不超过草稿剩余期限。链接持有者在有效期内能读取文件，要求即时撤权时不启用直链。
- 上传原件键为 `chat/uploads/{uuid}`，生成原件键为 `chat/generated/{uuid}`。图片在写入时同步生成最长边 640 像素的 PNG，键为原件键加 `.preview.png`。两份都写完才发布 ID。预览不替代上游输入或下载原件。未绑定草稿 24 小时过期，清理任务删除对应对象后才移除记录。两个前缀都包含需长期保留的文件，勿设置统一到期删除规则。
- 检查重启后原件仍可读取。单机单卷没有高可用保证。备份 MySQL 及对应私有对象至独立故障域，定期恢复抽检。禁止在保留数据的环境使用 `down -v`。监控磁盘余量及清理失败日志。
- 已有阿里云 OSS 数据时，先暂停上传和附件发送，等待在途任务完成并停旧实例。保留数据库记录，按原对象键复制原件并为图片补齐上述缩略图，核对数量与校验和，再统一切换实例。未使用过附件时可跳过。没有自动搬迁或双写。需回退时先停写并核对切换后的新增数据，避免出现数据库引用缺失。

参考 [RustFS Docker 部署](https://docs.rustfs.com/en/installation/container/docker) 和 [AWS Java SDK 预签名](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/examples-s3-presign.html)。
