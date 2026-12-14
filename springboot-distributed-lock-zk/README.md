# springboot-distributed-lock-zk

> 编号：436 · 域 20 · **状态：已完成（2026-12-14）** · 端口：**8436**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 总进度：[docs/进度.md](../docs/进度.md)

## 1. 适用场景

多个进程要改同一笔订单、库存或定时任务，又暂时没有 Redis。ZooKeeper 的临时顺序节点可以做互斥。国内更常见的是清单 #96 的 Redisson；本模块用来对照 Curator 的三种配方差在哪。

## 2. 出现频率与推荐度

- 频率：专项
- 推荐度：对照
- 整理优先级：P2

## 3. 依赖与版本

- `curator-recipes` 5.8.0：`InterProcessMutex`、`InterProcessSemaphoreMutex`、`InterProcessReadWriteLock`
- `curator-test` 5.8.0：进程内 `TestingServer`（ZooKeeper 3.9.2）
- `springboot-common` 的统一 `R`

详见 [docs/03-依赖与版本.md](docs/03-依赖与版本.md)。

## 4. 关键配置

端口 `8436`。默认 `zk.lock.mode=embedded`，本进程自己拉起 ZooKeeper，不占用 2181，也不启 ZK AdminServer（避免占 8080）。已有集群时改成 `external` 并填写 `connect-string`。

详见 [docs/04-关键配置.md](docs/04-关键配置.md)。

## 5. 核心代码要点

| 类 | 作用 |
|---|---|
| `ZkLockConfiguration` | 嵌入式 TestingServer + Curator 客户端 |
| `ZkLockFactory` | 按资源名打开互斥、信号量或读写锁；读和写共用一条路径 |
| `ZkLockService` | 一次临界区：获取、可选重入、停留、释放 |
| `ZkLockCompare` | 实测重入、互斥、读共享、写锁降级、读锁不能升级 |
| `ZkLockController` | `/overview`、`/critical`、`/compare` |

重入记在**同一把锁对象**的线程表里。再 `new` 一把同路径的 `InterProcessMutex`，即使还是这个线程，也要重新排队。`InterProcessSemaphoreMutex` 本身不可重入。

细节：[docs/05-核心代码要点.md](docs/05-核心代码要点.md)。

## 6. 验证步骤

```bash
mvn -pl springboot-distributed-lock-zk -am test
```

或启动后按 [api.http](api.http) 点。步骤：[docs/06-验证步骤.md](docs/06-验证步骤.md)。

## 怎么观察（学习用）

| 方式 | 看什么 |
|---|---|
| 接口优先 | `POST /api/zk-lock/compare` 的重入、互斥、读共享、降级字段 |
| 日志 | `[zk-lock]`：连接串、临界区是否拿到、对照摘要 |

总指南：[docs/学习观测指南.md](../docs/学习观测指南.md)

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。

## 8. 对照方案

见 [docs/08-对照方案.md](docs/08-对照方案.md)。
