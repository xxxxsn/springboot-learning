# springboot-db-lock

> 编号：68 · 域 03 · **状态：已完成（2026-12-14）** · 端口：**8068**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 总进度：[docs/进度.md](../docs/进度.md)

用嵌入式 H2 对照五种扣库存，并演示两行交叉加锁形成的死锁。不依赖本机 MySQL，也不用 ORM，锁出现在能直接看见的 SQL 里。

## 1. 适用场景

下单扣库存、余额扣减、以及「两个事务各锁一行再去锁对方」这种死锁。库存计数器优先用单条条件更新；读到数据后还要做一段业务再写，用悲观锁或乐观锁。

## 2. 出现频率与推荐度

- 频率：高频
- 推荐度：推荐
- 整理优先级：P0

## 3. 依赖与版本

- `spring-boot-starter-jdbc`（`JdbcClient`，版本随 Boot 3.5.16）
- `com.h2database:h2`（runtime，版本由 Boot BOM 管理）
- `springboot-common`（统一 `R`、业务异常）

## 4. 关键配置

```yaml
server.port: 8068
spring.datasource.url: jdbc:h2:mem:dblock;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=3000
demo.db-lock.unsafe-pause-millis: 200
demo.db-lock.deadlock-peer-wait-millis: 4000
```

`DB_CLOSE_DELAY=-1` 避免连接归还后内存库被清掉。`LOCK_TIMEOUT` 让死锁检测失效时 3 秒失败，而不是把测试挂死。

## 5. 核心代码要点

| 写法 | 类 | 为什么这样 |
|---|---|---|
| 丢失更新 | `StockDeductService.unsafe` | 读到旧值再写绝对值，后写覆盖先写 |
| 条件更新 | `conditionalDecrease` | `WHERE stock >= qty` 和扣减是同一条语句 |
| 乐观锁 | `optimisticDecrease` | 版本和库存都进 WHERE；冲突由 `OptimisticRetryService` 另起事务重试 |
| 悲观锁 | `findByIdForUpdate` | 行锁守到事务结束，所以钩子能测出临界区重叠为 1 |
| 死锁 | `RowLockTxService.lockInOrder` | 等待对端必须写在事务方法里面，否则第一把锁已经随提交释放 |

并发入口是 `ConcurrentDeductService`：工人线程调用另一个 Bean，事务和连接才会按线程分开。

## 6. 验证步骤

```bash
mvn -pl springboot-db-lock -am test
mvn -pl springboot-db-lock -am spring-boot:run
```

浏览器或 `api.http` 调用 `POST /api/db-lock/stocks/2/concurrent`。看 `oversold`、`conflictCount`、`maxOverlap`。死锁看 `POST /api/db-lock/deadlock` 的 `leftOutcome` / `rightOutcome`。

## 怎么观察（学习用）

| 方式 | 看什么 |
|---|---|
| 接口优先 | 并发报告里的 `finalStock` 与成功次数；死锁报告里是否 `deadlockObserved=true` |
| 日志 | `[db-lock]`：乐观锁冲突重试、悲观锁排队的线程名、`deadlock-left/right` 各持有哪一行 |

总指南：[docs/学习观测指南.md](../docs/学习观测指南.md)

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。最常见的两个：`FOR UPDATE` 写在了没有事务的方法上；乐观锁冲突不重试，库存剩着但人以为超卖了。

## 8. 对照方案

见 [docs/08-对照方案.md](docs/08-对照方案.md)。Redis 侧的原子扣减是 #95，跨进程锁是 #96。
