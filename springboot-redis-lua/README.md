# springboot-redis-lua

> 编号：95 · 域 04 · **状态：已完成（2026-12-14）** · 端口：**8095**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 总进度：[docs/进度.md](../docs/进度.md)

用真实 Redis 跑三段 Lua：原子扣库存、比较并设置、两个余额一起转。对照客户端先 GET 再 SET 的丢失更新，并演示 EVALSHA 在 SCRIPT FLUSH 之后退回 EVAL。

## 1. 适用场景

要在 Redis 里把多条命令当成一件事做完：扣减前先判断余量、比较旧值再写、两个 key 同时改。限流脚本在 #97，分布式锁在 #96，这里只讲「为什么必须是一段脚本」。

## 2. 出现频率与推荐度

- 频率：高频
- 推荐度：推荐
- 整理优先级：P1

## 3. 依赖与版本

- `spring-boot-starter-data-redis`（Lettuce，随 Boot 3.5.16）
- `springboot-common`
- 运行时需要本机 `redis-server`。没有 Docker。测试自己拉起一个临时实例，不占用 6379

## 4. 关键配置

```yaml
server.port: 8095
spring.data.redis.host: 127.0.0.1
spring.data.redis.port: 6379
learning.redis-lua.key-prefix: "learning:lua:{demo}:"
```

`{demo}` 是哈希标签。单机不按它分槽，但转账脚本的两个 key 必须能落在同一个槽里，所以前缀里先写上。

## 5. 核心代码要点

| 脚本 | 作用 |
|---|---|
| `stock-deduct.lua` | GET 判断和 DECRBY 在同一次脚本里，不够就不扣 |
| `compare-and-set.lua` | 旧值用字符串原样比较，对上才 SET |
| `transfer.lua` | 先确认两边 key 都在，再一减一加。转入不存在不会被 INCRBY 自动创建 |

`LuaScriptExecutor` 平时走 EVALSHA。服务端缓存被清掉会返回 NOSCRIPT，这时改 EVAL 并重新 SCRIPT LOAD。本地故意留着旧 SHA，才能看见这条失败路径。

非原子扣减在 `LuaOperationService.unsafeDeduct`：读到的绝对值再 SET 回去。

## 6. 验证步骤

```bash
# 测试会自己启动 redis-server
mvn -pl springboot-redis-lua -am test

# 手动看接口前，先保证 6379 上有 Redis
redis-server --daemonize yes --bind 127.0.0.1 --port 6379 --save "" --appendonly no
mvn -pl springboot-redis-lua -am spring-boot:run
```

并发扣减看 `oversold`。转账看 `sumConserved`。日志前缀 `[redis-lua]`。

## 怎么观察（学习用）

| 方式 | 看什么 |
|---|---|
| 接口优先 | `/stocks/{sku}/concurrent` 的 `finalStock` 与 `oversold`；`/transfer/concurrent` 的两边之和 |
| 日志 | `via=EVALSHA` 或 `via=EVAL`。FLUSH 之后应出现 `EVALSHA 返回 NOSCRIPT` |

总指南：[docs/学习观测指南.md](../docs/学习观测指南.md)

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。

## 8. 对照方案

见 [docs/08-对照方案.md](docs/08-对照方案.md)。
