# springboot-file-storage

> 编号：167 · 域 09 · **状态：已完成（2026-12-14）** · 端口：**8167**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 总进度：[docs/进度.md](../docs/进度.md)

## 1. 适用场景

业务不想为每家云写一套上传代码。x-file-storage 用同一套 `of(file).upload()`，换平台只改 `platform` 和 yml。

本模块只跑能在本机落盘的平台，用来看 API 和多平台配置，不去接阿里云、腾讯云账号。

## 2. 出现频率与推荐度

- 频率：常见
- 推荐度：对照
- 整理优先级：P2

## 3. 依赖与版本

`org.dromara.x-file-storage:x-file-storage-spring:2.3.0`。本地平台不需要额外云 SDK。

详见 [docs/03-依赖与版本.md](docs/03-依赖与版本.md)。

## 4. 关键配置

端口：`8167`

- 默认平台 `local-plus-1`：`storage-path` 是磁盘根，`base-path` 是逻辑前缀，`enable-access` 用 Spring 直接提供 `/file/**`
- 第二平台 `local-1`：旧写法，`base-path` 本身就是磁盘目录。启动日志会提示不推荐，新项目用 local-plus

MinIO、阿里云 OSS 的字段写在 `application.yml` 注释里，`enable-storage` 没有打开。

完整说明：[docs/04-关键配置.md](docs/04-关键配置.md)。

## 5. 核心代码要点

| 类 | 作用 |
|---|---|
| `FileStorageApplication` | `@EnableFileStorage` |
| `MemoryFileRecorder` | 按 URL 找回 FileInfo。不实现的话 `download(url)` 用不了 |
| `StorageNames` | 路径和扩展名。库本身不拦 `.exe` |
| `StorageDemoService` | `of(file).setPlatform().setPath().upload()`，以及 download / delete / exists |

细节：[docs/05-核心代码要点.md](docs/05-核心代码要点.md)。

## 6. 验证步骤

1. 启动日志有「加载本地升级版存储平台：local-plus-1」，旧 local 会带「已不推荐」
2. `POST /api/storage/upload`，用返回的 url 再下载
3. 同一个 url 的 path 用 GET 直接访问（local-plus 的 enable-access）
4. `platform=local-1` 再传一份，删掉其中一份，另一份还在
5. 其余见 `api.http` 与 [docs/06-验证步骤.md](docs/06-验证步骤.md)

## 怎么观察（学习用）

| 方式 | 看什么 |
|---|---|
| 接口 | `/api/storage/overview` 的 activePlatforms 和 documentedButDisabled |
| 启动日志 | 哪个平台被加载，旧 local 的不推荐提示 |
| 磁盘 | plus 根目录下的 `local-plus/demo/`，local 根目录下的 `demo/` |
| HTTP | 上传 url 的 path，例如 `/file/local-plus/demo/...` |

总指南：[docs/学习观测指南.md](../docs/学习观测指南.md)

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。

## 8. 对照方案

见 [docs/08-对照方案.md](docs/08-对照方案.md)。分片续传看 #165，预签名看 #166。
