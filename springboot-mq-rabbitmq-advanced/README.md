# springboot-mq-rabbitmq-advanced

> 编号：120 · 域 06 · **状态：已完成（2026-12-14）** · 端口：**8120**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 总进度：[docs/进度.md](../docs/进度.md)

## 1. 适用场景

消息已经能路由之后，还要回答：broker 有没有收下、路由失败能不能被发现、消费者处理到一半宕机会不会丢、拒绝和过期的消息去哪、延迟怎么做、同一条业务消息投递两次会不会做两次。

## 2. 出现频率与推荐度

- 频率：高频
- 推荐度：推荐
- 整理优先级：P0

## 3. 依赖与版本

- Spring Boot 3.5.16 / Spring AMQP 3.2.12（`spring-boot-starter-amqp`）
- `springboot-common`
- RabbitMQ 3.12.1。延迟插件 `rabbitmq_delayed_message_exchange` **3.12.0** 已在本环境启用
- 插件装不上时，`/delay/ttl` 和 `/delay/ttl-head` 仍然能说明延迟语义。限制写在 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)

## 4. 关键配置

```yaml
server.port: 8120
spring.rabbitmq.publisher-confirm-type: correlated
spring.rabbitmq.publisher-returns: true
spring.rabbitmq.template.mandatory: true
spring.rabbitmq.listener.simple.default-requeue-rejected: false
```

手动确认写在对应 `@RabbitListener(ackMode = "MANUAL")` 上，不把全局改成手动。重试进死信用单独的 `retryContainerFactory`。

## 5. 核心代码要点

| 案例 | 发生条件 | 接口 |
|---|---|---|
| 生产者 ack | 交换机存在且 routing key 能进队列 | `POST /confirm/ack` |
| 退回 | mandatory，没有队列匹配。confirm 仍是 ack，replyText=`NO_ROUTE` | `POST /confirm/unroutable` |
| 生产者 nack | 交换机不存在，channel 被关闭，ack=false | `POST /confirm/missing-exchange` |
| 消费者 ack | 处理完 `basicAck` | `POST /ack` |
| nack 重新入队 | 第一次 `basicNack(requeue=true)`，第二次 ack，`redelivered=true` | `POST /nack-requeue` |
| 拒绝进死信 | `basicReject(requeue=false)`，`x-death.reason=rejected` | `POST /reject` |
| TTL 死信 | 无消费者，消息过期，`reason=expired` | `POST /dlq/ttl` |
| 超长死信 | `x-max-length=1`，第二条把队头挤走，`reason=maxlen` | `POST /dlq/maxlen` |
| TTL 延迟 | 持有队列过期后死信到业务队列 | `POST /delay/ttl` |
| 队头阻塞 | 先 1800ms 再 300ms，短的也要等长的 | `POST /delay/ttl-head` |
| 插件延迟 | 头 `x-delay`。mandatory 会先收到一次 `NO_ROUTE`，到点仍会投递 | `POST /delay/plugin` |
| 插件无队头阻塞 | 300ms 比先发的 1800ms 先到 | `POST /delay/plugin-contrast` |
| 幂等 | 先占业务键再做副作用，重复消息直接 ack | `POST /idempotent` |
| 幂等失败顺序 | 没落键就重投，副作用变成 2 | `POST /idempotent/crash` |
| 重试后死信 | 失败 3 次，`RejectAndDontRequeueRecoverer`，`reason=rejected` | `POST /retry` |
| 重试后丢弃 | 没有 recoverer，框架 ack 把消息丢掉 | `POST /retry/drop` |

生产者 confirm 只表示 broker 收下了这次发布。它不等于进了队列，更不等于消费者处理成功。

## 6. 验证步骤

```bash
mvn -pl springboot-mq-rabbitmq-advanced -am test
mvn -pl springboot-mq-rabbitmq-advanced -am spring-boot:run
```

Broker 的起法和 #119 相同。插件安装见 [docs/06-验证步骤.md](docs/06-验证步骤.md)。

## 怎么观察（学习用）

| 方式 | 看什么 |
|---|---|
| 混合 | 响应里的 `confirm`、`deathReason`、`elapsedMs`、`sideEffect`、`attempts`、`matched` |
| 日志 | `[rabbitmq-advanced] confirm` / `return` / `consumed` |
| 重试失败 | 控制台会有预期内的 `IllegalStateException` 栈，这是案例本身，不是测试挂了 |

总指南：[docs/学习观测指南.md](../docs/学习观测指南.md)

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。

## 8. 对照方案

见 [docs/08-对照方案.md](docs/08-对照方案.md)。
