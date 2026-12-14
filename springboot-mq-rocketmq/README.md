# springboot-mq-rocketmq

> 编号：124 · 域 06 · **状态：已完成（2026-12-14）** · 端口：**8124**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 总进度：[docs/进度.md](../docs/进度.md)

## 1. 适用场景

业务上要发普通消息、按 Tag 或 SQL 挑选消费者、保证同一业务键有序、延迟一会儿再投、一次提交一小批，或者用 RocketMQ 自己的半消息做事务。对照的是同步 / 异步 / 单向三种发送，以及集群消费和广播消费。

## 2. 出现频率与推荐度

- 频率：常见
- 推荐度：对照
- 整理优先级：P1

## 3. 依赖与版本

- `rocketmq-spring-boot-starter` **2.3.6**（Remoting 客户端，内含 `rocketmq-client` **5.3.2**）
- Broker 镜像 / 二进制同样是 **Apache RocketMQ 5.3.2**
- 父 POM 把 client、acl、common、remoting、srvutil 钉在 5.3.2。Spring Cloud Alibaba BOM 会把它们降到 5.3.1，不钉就会和 Broker 错位
- 不用 `rocketmq-v5-client-spring-boot-starter`。gRPC 那套 Spring 注解盖不住 SQL92、事务监听器和本模块要对照的发送方式

## 4. 关键配置

```yaml
server.port: 8124
rocketmq.name-server: ${ROCKETMQ_NAMESRV:127.0.0.1:9876}
rocketmq.producer.group: rmq124-producer
rocketmq.producer.enable-msg-trace: false
```

Broker 见 `docker/rocketmq/broker.conf`：`enablePropertyFilter=true`，事务回查 `transactionCheckInterval=3000`。

## 5. 核心代码要点

| 案例 | 入口 | 看什么 |
|---|---|---|
| 同步 / 异步 / 单向 | `POST /api/rocketmq/send/sync\|async\|oneway` | SendResult 有没有；收件箱是否最终出现 |
| Tag | `POST /send/tag` | `tag-paid` 只有 PAID，`tag-all` 还有 OTHER |
| SQL92 | `POST /send/sql92` | `amount>100` 与 `amount<=100` 各一条 |
| 顺序 vs 并发 | `POST /send/order` | 同一 hashKey；完成顺序 123 对不上 123 |
| 延迟级别 / 任意秒 | `POST /send/delay-level`、`/send/delay-seconds` | 300ms 内不到，之后才到 |
| 批量 | `POST /send/batch` | 一次发送，三次 `onMessage` |
| 广播 vs 集群 | `POST /send/broadcast-vs-cluster` | 集群不重复，广播两边都是全量 |
| 请求-响应 | `POST /send/rpc` | 回复正文 `pong:` |
| 事务 | `POST /send/transaction?decision=` | COMMIT 可见，ROLLBACK 不可见，UNKNOWN 等回查 |

## 6. 验证步骤

```bash
docker compose -f docker/docker-compose.yml --profile rocketmq up -d
mvn -pl springboot-mq-rocketmq -am test
mvn -pl springboot-mq-rocketmq -am spring-boot:run
```

没有 Docker 时，测试会使用 `ROCKETMQ_HOME` 或 `/opt/rocketmq-5.3.2`，否则下载官方 5.3.2 二进制。堆通过 `JAVA_OPT_EXT` 压到 256m。

## 怎么观察（学习用）

| 方式 | 看什么 |
|---|---|
| 接口优先 | 发送回执里的 `sendStatus`、`queueId` |
| 混合 | `GET /api/rocketmq/inbox?caseId=&token=` 对消费结果；日志搜 `[rocketmq]` |

总指南：[docs/学习观测指南.md](../docs/学习观测指南.md)

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。

## 8. 对照方案

- 重试、死信、轨迹、内存幂等：#125
- 本地消息表：#123（本模块只做 RocketMQ 半消息，不写业务库）
- 延迟消息横评：#295，这里不做
