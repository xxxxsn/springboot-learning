# springboot-mq-rabbitmq

> 编号：119 · 域 06 · **状态：已完成（2026-12-14）** · 端口：**8119**  
> 展开笔记：[docs/](docs/) · 自测：[api.http](api.http) · 总进度：[docs/进度.md](../docs/进度.md)

## 1. 适用场景

业务消息要按「只给一个人」「多人抢活」「广播」「按关键字路由」「按主题通配」分发时，先分清五种模式和交换机类型。生产者确认、死信、延迟、幂等在 [#120](../springboot-mq-rabbitmq-advanced/README.md)。

## 2. 出现频率与推荐度

- 频率：高频
- 推荐度：推荐
- 整理优先级：P0

## 3. 依赖与版本

- Spring Boot 3.5.16 管理的 `spring-boot-starter-amqp`（本仓库解析为 Spring AMQP 3.2.12）
- `springboot-common`（统一 `R`）
- 运行时需要 RabbitMQ。本环境用的是 Ubuntu 包 **3.12.1**，监听 `localhost:5672`，账号 `guest/guest`

## 4. 关键配置

```yaml
server.port: 8119
spring.rabbitmq.listener.simple.prefetch: 1
spring.rabbitmq.listener.simple.acknowledge-mode: auto
spring.rabbitmq.listener.simple.default-requeue-rejected: false
```

账号可用环境变量 `RABBITMQ_USERNAME` / `RABBITMQ_PASSWORD` 覆盖，默认 `guest`。

## 5. 核心代码要点

| 模式 | 交换机 | 路由规则 | 接口 |
|---|---|---|---|
| 简单 | 默认（空字符串） | routing key = 队列名 | `POST /api/rabbitmq/simple` |
| 工作队列 | 默认 | 一个队列，两个竞争消费者，prefetch=1 | `POST /api/rabbitmq/work` |
| 发布订阅 | fanout `learn.119.fanout` | 忽略 routing key，邮件和短信各一份 | `POST /api/rabbitmq/fanout` |
| 路由 | direct `learn.119.direct` | `order` / `pay` 整段相等；审计队列两个都收 | `POST /api/rabbitmq/direct` |
| 主题 | topic `learn.119.topic` | `order.#`、`*.pay.*`、`#` | `POST /api/rabbitmq/topic` |
| 头交换机 | headers `learn.119.headers` | `x-match=all/any`，看 format、type | `POST /api/rabbitmq/headers` |

交换机是复制：一条消息可以进每一个匹配队列。工作队列是竞争：同一条消息只会被其中一个消费者确认。

本模块没有开 mandatory。没有绑定的 direct key、对不上的 headers，会被 broker 直接丢弃。退回和 nack 见 #120。

## 6. 验证步骤

先起 broker（二选一）：

```bash
# 本机已安装 rabbitmq-server 时
sudo rabbitmq-server -detached

# 或 Docker
docker compose -f docker/docker-compose.yml --profile rabbitmq up -d
```

```bash
mvn -pl springboot-mq-rabbitmq -am test
mvn -pl springboot-mq-rabbitmq -am spring-boot:run
```

见 [docs/06-验证步骤.md](docs/06-验证步骤.md) 和 [api.http](api.http)。

## 怎么观察（学习用）

| 方式 | 看什么 |
|---|---|
| 混合 | POST 响应里的 `matched`、`expectedQueues`、`consumed` |
| 日志 | 控制台搜 `[rabbitmq] publish` 和 `[rabbitmq] consumed` |
| 管理台 | 若启用了 `rabbitmq_management`，打开 `http://localhost:15672`（guest/guest）看队列 |

总指南：[docs/学习观测指南.md](../docs/学习观测指南.md)

## 7. 常见坑与排障

见 [docs/07-常见坑与排障.md](docs/07-常见坑与排障.md)。

## 8. 对照方案

见 [docs/08-对照方案.md](docs/08-对照方案.md)。
