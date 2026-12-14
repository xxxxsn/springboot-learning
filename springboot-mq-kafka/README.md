# springboot-mq-kafka

> 编号：121 · 域 06 · **状态：已完成（2026-12-14）** · 端口：**8121**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 总进度：[docs/进度.md](../docs/进度.md)

## 1. 适用场景

要搞清 Kafka 消息落在哪个分区、一个消费组里谁在读、offset 提交到哪、失败之后从哪再读。幂等、事务、EOS 在 [#122](../springboot-mq-kafka-advanced/README.md)。

## 2. 出现频率与推荐度

- 频率：高频
- 推荐度：推荐
- 整理优先级：P1

## 3. 依赖与版本

- Spring Boot 3.5.16 / Java 21
- `spring-kafka` 3.3.16（Boot BOM 管理），传递 `kafka-clients` 3.9.2
- 这个 BOM **没有** `spring-boot-starter-kafka` 坐标（3.5.16 的 starter 目录和 Maven Central 都没有）。自动配置仍在 `spring-boot-autoconfigure` 的 `KafkaAutoConfiguration`，classpath 上有 `KafkaTemplate` 就会装配
- Broker：`apache/kafka:3.9.2`，与客户端同一版本

## 4. 关键配置

```yaml
server.port: 8121
spring.kafka.bootstrap-servers: localhost:9092
```

单节点 broker 需要：

```text
offsets.topic.replication.factor=1
group.initial.rebalance.delay.ms=0
```

## 5. 核心代码要点

| 案例 | 类 | 看什么 |
|---|---|---|
| 相同 key | `PartitionScenario#sameKey` | murmur2 取模；显式 partition 覆盖 key |
| 无 key | `PartitionScenario#noKey` | 粘滞分区，写满 `batch.size` 才换 |
| 同组分摊 | `ConsumerGroupScenario#share` | 一个分区同时只属于一个成员 |
| 不同组 | `ConsumerGroupScenario#broadcast` | 每个 group.id 各读全量 |
| 空闲消费者 | `ConsumerGroupScenario#idle` | 消费者多于分区时有人分到空集合 |
| rebalance | `ConsumerGroupScenario#rebalance` | 第二个成员加入后分配被拆开 |
| 不提交就关闭 | `OffsetScenario#processingFailureRedelivers` | 从最早未提交位置重读 |
| 部分提交 | `OffsetScenario#resumeFromCommittedOffset` | 提交的是下一条 offset |
| 提交后跳过 | `OffsetScenario#commitSkipsProcessed` | 旧消息不再出现 |
| 自动提交 | `OffsetScenario#autoCommitRunsAheadOfProcessing` | `close()` 提交的是 poll 已经推进的 position |
| 提交失败 | `OffsetScenario#commitFailsAfterPollTimeout` | `max.poll.interval.ms` 到期后 `CommitFailedException` |
| seek | `SeekScenario#replay` | 未分配就 seek 会失败；`seek` / `seekToBeginning` 只改本地位置 |

## 6. 验证步骤

```bash
docker compose -f docker/docker-compose.yml --profile kafka up -d
mvn -pl springboot-mq-kafka -am test
mvn -pl springboot-mq-kafka -am spring-boot:run
```

见 [docs/06-验证步骤.md](docs/06-验证步骤.md) 和 [api.http](api.http)。

## 怎么观察（学习用）

| 方式 | 看什么 |
|---|---|
| 接口优先 | 每个 POST 的 `data.whatItShows`、`data.pitfall`，以及分区 / offset / 分配列表 |
| 日志 | 案例结束时的 `topic=` 一行 |

测试不依赖本机 9092：`@EmbeddedKafka(kraft = true)` 拉起同版本 KRaft broker。手动跑接口时才需要 compose。

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。

## 8. 对照方案

见 [docs/08-对照方案.md](docs/08-对照方案.md)。
