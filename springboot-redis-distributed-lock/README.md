# springboot-redis-distributed-lock

> 编号：96 · 域 04 · **状态：已完成（2026-12-14）** · 端口：**8096**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 总进度：[docs/进度.md](../docs/进度.md)

自己实现一把 Redis 锁：获取和释放都在 Lua 里校验令牌，持有期间用看门狗续期，并用 `@DistributedLock` 按 SpEL 加在方法上。不依赖 Redisson，也不需要 Docker。测试会另起一个 `redis-server`。

## 1. 适用场景

多实例只能有一个在跑的任务：扣库存以外的互斥、定时任务防重、下单时按订单号串行。库存计数本身更适合 #68 的条件更新或 #95 的 Lua 扣减；锁解决的是「一段代码不能同时进」。

## 2. 出现频率与推荐度

- 频率：高频
- 推荐度：推荐
- 整理优先级：P0

## 3. 依赖与版本

- `spring-boot-starter-data-redis`（Lettuce，Boot 3.5.16）
- `spring-boot-starter-aop`（注解切面）
- `springboot-common`
- 本机 `redis-server`。测试进程不占用 6379

## 4. 关键配置

```yaml
server.port: 8096
spring.data.redis.host: 127.0.0.1
spring.data.redis.port: 6379
learning.dlock.key-prefix: "learning:dlock:{demo}:"
```

租约和等待写在每次加锁或注解上，不放进全局配置，避免把注解里的数字悄悄改掉。

## 5. 核心代码要点

| 部分 | 类 / 脚本 | 为什么 |
|---|---|---|
| 获取 | `acquire.lua` | HSET 和 PEXPIRE 同一次脚本。拆成 SETNX + EXPIRE 会留下没有过期时间的锁 |
| 释放 | `unlock.lua` | 令牌不一致就返回 -1，不 DEL。租约到期后别人已经拿到的锁不能被旧持有者删掉 |
| 续期 | `renew.lua` + 看门狗线程 | 只续自己的令牌。连续三次失败就停，避免把别人的租约越续越长 |
| 重入 | hash 字段 `count` | 同一线程外层再进内层注解时复用令牌。次数在 Redis 里，不在 ThreadLocal 里假装 |
| 注解 | `DistributedLockAspect` | SpEL 用方法参数名。finally 里释放失败只打日志，不盖住业务异常 |

令牌记在线程本地。HTTP 不把令牌返回给浏览器再拿回来解锁，否则任何一个调用方都能解。

## 6. 验证步骤

```bash
mvn -pl springboot-redis-distributed-lock -am test

redis-server --daemonize yes --bind 127.0.0.1 --port 6379 --save "" --appendonly no
mvn -pl springboot-redis-distributed-lock -am spring-boot:run
```

并发接口看 `maxOverlap`，应为 1。错误令牌看 `NOT_OWNER`。看门狗看日志 `[dlock] 看门狗续期`。

## 怎么观察（学习用）

| 方式 | 看什么 |
|---|---|
| 接口优先 | `POST /concurrent` 的 `maxOverlap`；`POST /mismatch` 的 `tokenUnchanged` |
| 日志 | `[dlock]`：拿到锁、重入、超时、续期、令牌不匹配 |

总指南：[docs/学习观测指南.md](../docs/学习观测指南.md)

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。

## 8. 对照方案

见 [docs/08-对照方案.md](docs/08-对照方案.md)。
