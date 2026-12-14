# springboot-web-repeatsubmit

> 编号：163 · 域 08 · **状态：已完成（2026-12-14）** · 端口：**8163**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 总进度：[docs/进度.md](../docs/进度.md)

## 1. 适用场景

表单连点、重复下单、支付回调重放。短间隔要直接拒绝；同一笔业务重复送到时，要交还第一次的结果，不能再扣一次。

## 2. 出现频率与推荐度

- 频率：高频
- 推荐度：推荐
- 整理优先级：P0

## 3. 依赖与版本

- `spring-boot-starter-aop`（AspectJ，Boot 3.5.16 管理）
- `springboot-common` 的统一 `R`
- 不引入 Redis。这是单机内存实现

详见 [docs/03-依赖与版本.md](docs/03-依赖与版本.md)。

## 4. 关键配置

端口 `8163`。间隔和保留时间写在注解上，没有额外开关。

详见 [docs/04-关键配置.md](docs/04-关键配置.md)。

## 5. 核心代码要点

| 类 | 作用 |
|---|---|
| `RepeatSubmit` | 同一用户、同一路径，间隔内第二次 409 |
| `Idempotent` | `Idempotency-Key` 重复时返回第一次的结果 |
| `SubmissionGuard` | 原子占位 |
| `IdempotencyStore` | 记住成功结果；并发后来者等待，失败不落记录 |
| `RepeatSubmitExceptionHandler` | 写成 HTTP 409/400，而不是 200 信封 |

细节：[docs/05-核心代码要点.md](docs/05-核心代码要点.md)。

## 6. 验证步骤

```bash
mvn -pl springboot-web-repeatsubmit -am test
```

步骤：[docs/06-验证步骤.md](docs/06-验证步骤.md)。

## 怎么观察（学习用）

| 方式 | 看什么 |
|---|---|
| 接口优先 | 连点 `/orders` 第二次 HTTP 409；同一幂等键第二次 `Idempotent-Replayed: true`，金额仍是第一次的 |
| 日志 | `[repeat] reject`、`[idempotent] replay` |
| 计数 | `/stats` 里被拦住或重放的请求不加 |

总指南：[docs/学习观测指南.md](../docs/学习观测指南.md)

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。

## 8. 对照方案

见 [docs/08-对照方案.md](docs/08-对照方案.md)。
