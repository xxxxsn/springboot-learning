# springboot-file-minio

> 编号：166 · 域 09 · **状态：已完成（2026-12-14）** · 端口：**8166**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 总进度：[docs/进度.md](../docs/进度.md)

## 1. 适用场景

文件不落在应用磁盘上，而是交给 S3 兼容的对象存储：服务端代传，或签发一个限时 URL 让客户端自己上传、下载、删除。

## 2. 出现频率与推荐度

- 频率：高频
- 推荐度：推荐
- 整理优先级：P0

## 3. 依赖与版本

- `io.minio:minio:9.0.4`（官方 Java SDK，examples 在 9.0.4 tag）
- `org.gaul:s3proxy:4.3.0`（默认嵌入，用来在没有 Docker 时提供 S3 API）

详见 [docs/03-依赖与版本.md](docs/03-依赖与版本.md)。

## 4. 关键配置

端口：`8166`

`demo.minio.mode=embedded`（默认）在进程内起 S3Proxy，随机端口，测试和本地启动都不需要 Docker。  
`mode=remote` 时连 `demo.minio.endpoint`，可配合 `docker compose --profile minio up -d`。

教学密钥：`local-identity` / `local-credential`。不是生产口令。

完整说明：[docs/04-关键配置.md](docs/04-关键配置.md)。

## 5. 核心代码要点

| 类 | 作用 |
|---|---|
| `EmbeddedMinioConfiguration` | `BlobStores.create("transient")` + V4 鉴权 |
| `MinioDemoService` | put / get / stat / delete / presign，API 对齐官方示例 |
| `ObjectKeys` | 允许 `docs/a.txt` 这种前缀，拒绝 `..` |
| `MinioStartup` | 启动时 `bucketExists`，没有就 `makeBucket` |

预签名 URL 自己带签名。过期、改签名、用错方法、换对象键，都是存储直接返回 403，不经过本控制器。

细节：[docs/05-核心代码要点.md](docs/05-核心代码要点.md)。

## 6. 验证步骤

1. 启动日志 `[minio] 就绪 mode=embedded`
2. `PUT /api/minio/objects` 再下载，字节一致；同键再 PUT 是覆盖
3. `POST /api/minio/presign` 拿到 URL，用 HTTP 客户端直接访问，不要加 Authorization
4. 其余见 `api.http` 与 [docs/06-验证步骤.md](docs/06-验证步骤.md)

## 怎么观察（学习用）

| 方式 | 看什么 |
|---|---|
| 接口 | `/api/minio/overview` 看实际 endpoint（embedded 不是 9000） |
| 预签名 | URL 的查询串有 `X-Amz-Signature`、`X-Amz-Expires`。日志不打印整段 URL |
| 存储响应 | 403 的 body 是 XML。过期时能看到 expired |

总指南：[docs/学习观测指南.md](../docs/学习观测指南.md)

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。

## 8. 对照方案

见 [docs/08-对照方案.md](docs/08-对照方案.md)。本地分片在 #165，多平台封装在 #167。
