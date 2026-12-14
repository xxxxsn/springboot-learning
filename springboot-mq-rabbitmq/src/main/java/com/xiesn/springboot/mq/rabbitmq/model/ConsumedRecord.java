package com.xiesn.springboot.mq.rabbitmq.model;

/**
 * 消费者真正拿到消息后的记录。队列名、routing key、交换机名都来自 AMQP 头，不是发布端自己填的。
 *
 * @param id         消息 id
 * @param batchId    批次 id
 * @param pattern    模式名
 * @param queue      实际消费队列
 * @param consumer   消费者 tag，工作队列用来区分是哪个竞争消费者
 * @param exchange   实际交换机，默认交换机是空字符串
 * @param routingKey 实际 routing key
 * @param body       正文
 * @param receivedAt 消费时间
 */
public record ConsumedRecord(
        String id,
        String batchId,
        String pattern,
        String queue,
        String consumer,
        String exchange,
        String routingKey,
        String body,
        long receivedAt
) {
}
