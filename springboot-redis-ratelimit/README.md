# springboot-redis-ratelimit

> 编号：97 · 域 04 · **状态：已完成（2026-12-14）** · 端口：**8097**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 总进度：[docs/进度.md](../docs/进度.md)

## 1. 适用场景

对外开放的写接口、登录、验证码、抢购，需要按用户或 IP 挡住突发流量。固定窗口好写，滑动窗口和令牌桶用来避开窗口交界被打穿。

## 2. 出现频率与推荐度

- 频率：高频
- 推荐度：推荐
- 整理优先级：P0

## 3. 依赖与版本

- `spring-boot-starter-data-redis`（Boot 3.5.16 管理的 Lettuce）
- `springboot-common` 的统一 `R`
- 不引入 Redisson、Bucket4j、Guava

详见 [docs/03-依赖与版本.md](docs/03-依赖与版本.md)。

## 4. 关键配置

端口 `8097`。Redis 默认 `127.0.0.1:6379`。`learning.ratelimit.enabled=false` 时注解还在，但不再扣额度。

详见 [docs/04-关键配置.md](docs/04-关键配置.md)。

## 5. 核心代码要点

| 类 | 作用 |
|---|---|
| `RateLimit` | 方法注解覆盖类注解；`limit` 是次数或桶容量 |
| `RateLimitService` | 三段 Lua，一次 EVAL 做完判断和扣减 |
| `RateLimitInterceptor` | 拒绝时写 HTTP 429/503，不进控制器 |
| `RateLimitController` | 固定窗口、滑动窗口、令牌桶、按 IP |
| `TypedRateLimitController` | 类注解，以及方法注解如何覆盖它 |

细节：[docs/05-核心代码要点.md](docs/05-核心代码要点.md)。

## 6. 验证步骤

```bash
mvn -pl springboot-redis-ratelimit -am test
```

测试会自己拉起 `redis-server`。手动跑接口前，本机 6379 上要有 Redis。  
步骤：[docs/06-验证步骤.md](docs/06-验证步骤.md)。

## 怎么观察（学习用）

| 方式 | 看什么 |
|---|---|
| 接口优先 | 200 的 `X-RateLimit-*`；超限是 HTTP 429，`code=429` |
| 日志 | 拒绝时 `[ratelimit] reject algo=...`；Redis 挂了是 ERROR，响应 503 |
| Redis | 固定窗口是字符串计数，滑动窗口是 ZSET，令牌桶是 HASH |

总指南：[docs/学习观测指南.md](../docs/学习观测指南.md)

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。

## 8. 对照方案

见 [docs/08-对照方案.md](docs/08-对照方案.md)。
