# springboot-file-upload-local

> 编号：165 · 域 09 · **状态：已完成（2026-12-14）** · 端口：**8165**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 总进度：[docs/进度.md](../docs/进度.md)

## 1. 适用场景

浏览器或客户端要把文件交到本机磁盘：整文件一次传完，或者大文件切开传、中途失败后按任务号续传、同一份内容不重复落盘。

## 2. 出现频率与推荐度

- 频率：高频
- 推荐度：推荐
- 整理优先级：P0

## 3. 依赖与版本

不引入上传组件。校验、哈希、落盘都在本模块里，方便看清分片和秒传各自依赖什么。

详见 [docs/03-依赖与版本.md](docs/03-依赖与版本.md)。

## 4. 关键配置

端口：`8165`

大小有三道闸，从外到内：Tomcat 的 `max-http-form-post-size`、`spring.servlet.multipart.*`、`demo.file.max-*-bytes`。教学默认业务上限 5MB，测试里收成 64 字节，所以超限用例不用造大文件。

磁盘路径只用服务端生成的 fileId。原始文件名只进元数据。

完整说明：[docs/04-关键配置.md](docs/04-关键配置.md)。

## 5. 核心代码要点

| 类 | 作用 |
|---|---|
| `UploadGuard` | 文件名、Content-Type、魔数 |
| `SimpleUploadService` | 整文件上传、下载、删除、按哈希秒传 |
| `ChunkUploadService` | 初始化、断点查询、乱序分片、合并 |
| `LocalDiskStore` | `objects/`、`hashes/`、`uploads/` |
| `FileUploadExceptionHandler` | 业务失败带真实 HTTP 状态；区分容器超限和业务超限 |

秒传只认已经合并完成的整文件。未完成的分片不进哈希索引，丢了 uploadId 就续不上。

细节：[docs/05-核心代码要点.md](docs/05-核心代码要点.md)。

## 6. 验证步骤

1. 启动后日志有 `[file-upload] 就绪`
2. `POST /api/files` 上传，再 `GET /api/files/{fileId}` 对字节
3. 同一内容再传，`instant=true` 且 fileId 不变
4. 分片可以乱序；缺片合并是 409；坏片重传后能合并
5. 其余见 `api.http` 与 [docs/06-验证步骤.md](docs/06-验证步骤.md)

## 怎么观察（学习用）

| 方式 | 看什么 |
|---|---|
| 接口优先 | 状态码和 `code`。413 看文案区分容器上限和业务上限 |
| 日志 | `[file-upload]`：写入、秒传命中、拒绝原因 |
| 磁盘 | `{storage}/objects/{fileId}/data.bin`，文件名不在路径里 |

总指南：[docs/学习观测指南.md](../docs/学习观测指南.md)

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。

## 8. 对照方案

见 [docs/08-对照方案.md](docs/08-对照方案.md)。对象存储和多云封装在 #166、#167。
