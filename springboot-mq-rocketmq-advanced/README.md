# springboot-mq-rocketmq-advanced

> 编号：125 · 域 06 · **状态：已完成（2026-12-14）** · 端口：**8125**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 总进度：[docs/进度.md](../docs/进度.md)

## 1. 适用场景

消费失败之后消息去哪、重试几次会进死信、死信怎么再处理，以及怎么打开消息轨迹。顺序消费失败时会暂停队列，并发消费失败时同队列的下一条还能继续，这个差别放在一起看。

## 2. 出现频率与推荐度

- 频率：常见
- 推荐度：了解
- 整理优先级：P2

## 3. 依赖与版本

与 #124 相同：`rocketmq-spring-boot-starter` 2.3.6，客户端和 Broker 都是 5.3.2。轨迹主题是 `RMQ_SYS_TRACE_TOPIC`。

## 4. 关键配置

```yaml
server.port: 8125
rocketmq.producer.enable-msg-trace: true
rocketmq.producer.customized-trace-topic: RMQ_SYS_TRACE_TOPIC
```

消费端在监听器上 `enableMsgTrace=true`。只开生产者只能看到 Pub，看不到 SubAfter。

并发重试把 `delayLevelWhenNextConsume` 设为 1，大约每秒重投一次。顺序重试看 `suspendCurrentQueueTimeMillis=1000`，延迟级别对它无效。死信用 `maxReconsumeTimes=2`。

## 5. 核心代码要点

| 案例 | 入口 | 看什么 |
|---|---|---|
| 并发重试 | `POST /retry/concurrent` | B 在 A 重试成功之前就处理完 |
| 顺序重试 | `POST /retry/orderly` | B 的成功时间不早于 A 的成功时间 |
| 死信 | `POST /dlq/send` 再 `GET /dlq` | `%DLQ%rmq125-dlq-group` |
| 重放 | `POST /dlq/replay?token=` | 新消息进 `dlq-replay`，msgId 变了 |
| 轨迹 | `POST /trace/send` 再 `GET /trace` | Pub 和 SubAfter |
| 幂等 | `POST /idempotent` | 同一 KEYS 执行一次。内存表，重启就丢 |

## 6. 验证步骤

```bash
docker compose -f docker/docker-compose.yml --profile rocketmq up -d
mvn -pl springboot-mq-rocketmq-advanced -am test
mvn -pl springboot-mq-rocketmq-advanced -am spring-boot:run
```

Broker 与 #124 共用 9876 / 10911。两个模块不要同时占这组端口起第二套 Broker。

## 怎么观察（学习用）

| 方式 | 看什么 |
|---|---|
| 日志优先 | `[rocketmq-advanced]`，失败那次会打出异常栈，这是案例本身 |
| 接口 | `GET /api/rocketmq-advanced/attempts?caseId=&token=` |
| 轨迹 | `GET /api/rocketmq-advanced/trace?msgId=`，内部最多等 10 秒 |

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。

## 8. 对照方案

基础发送、过滤、定时、事务在 #124。本地消息表在 #123，本模块不做。幂等这里只用内存，重启即失，不要把它当成生产方案。
