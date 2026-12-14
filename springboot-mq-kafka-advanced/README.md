# springboot-mq-kafka-advanced

> 编号：122 · 域 06 · **状态：已完成（2026-12-14）** · 端口：**8122**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 分区与 offset：[../springboot-mq-kafka/README.md](../springboot-mq-kafka/README.md)

## 1. 适用场景

生产者重试会不会写出重复、同一条 key 的顺序在什么条件下会被打乱、事务提交和中止对两种隔离级别分别可见什么、消费 offset 和下游消息能不能放进同一个事务。

## 2. 出现频率与推荐度

- 频率：常见
- 推荐度：对照
- 整理优先级：P1

## 3. 依赖与版本

与 #121 相同：`spring-kafka` 3.3.16、`kafka-clients` 3.9.2、broker `apache/kafka:3.9.2`。  
Boot 3.5.16 没有 `spring-boot-starter-kafka` 坐标。事务生产者工厂在 `KafkaTransactionConfig` 里调用 `setTransactionIdPrefix`。

## 4. 关键配置

```yaml
server.port: 8122
spring.kafka.producer.transaction-id-prefix: kafka-adv-
spring.kafka.producer.acks: all
spring.kafka.consumer.isolation-level: read_committed
spring.kafka.consumer.enable-auto-commit: false
```

单节点还要：

```text
transaction.state.log.replication.factor=1
transaction.state.log.min.isr=1
```

默认副本因子是 3，`initTransactions()` 会一直等 ISR。

## 5. 核心代码要点

| 案例 | 入口 | 看什么 |
|---|---|---|
| 两次 send | `IdempotenceScenario#twoSendsAreNotDeduplicated` | 幂等不去掉两次业务发送 |
| 配置约束 | `IdempotenceScenario#configGuard` | 显式幂等时 acks=1 或 in-flight>5 直接失败 |
| 同 key 顺序 | `OrderingScenario#sameKey` | 一个分区内顺序等于发送顺序 |
| 跨分区 | `OrderingScenario#crossPartition` | 各分区有序，没有全局顺序 |
| 乱序条件 | `OrderingScenario#retryInflightCondition` | 关掉幂等且 in-flight>1 且 retries>0 才有这个窗口 |
| 事务可见性 | `TransactionScenario#visibility` | commit / abort / 未结束，两种隔离级别 |
| Spring 模板 | `TransactionScenario#springTemplate` | `executeInTransaction` 正常则提交，抛异常则回滚 |
| EOS 提交 | `EosScenario#commitPath` | 下游可见，输入 offset 同时前进 |
| EOS 中止 | `EosScenario#abortPath` | read_committed 看不到输出；新消费者重读输入 |
| 消费端幂等 | `ConsumerIdempotenceScenario` | 业务号在 JVM 堆里；重启后认不出 |

## 6. 验证步骤

```bash
docker compose -f docker/docker-compose.yml --profile kafka up -d
mvn -pl springboot-mq-kafka-advanced -am test
mvn -pl springboot-mq-kafka-advanced -am spring-boot:run
```

接口从 `GET http://localhost:8122/api/kafka-advanced/overview` 开始。

## 怎么观察（学习用）

响应里的 `matchesDoc` / `atomic` / `memoryOnly` 是这次运行的结论，`whatItShows` 和 `pitfall` 写的是条件。  
`retryDedupShown` 和 `actualReorderInjected` 固定是 false：没有稳定的办法弄丢一次 Produce 应答，这两处不假装做出来了。

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。

## 8. 对照方案

见 [docs/08-对照方案.md](docs/08-对照方案.md)。
