package com.xiesn.springboot.mq.rabbitmq.model;

/**
 * 投到 RabbitMQ 里的演示消息。
 * <p>
 * {@code batchId} 把同一次接口调用发出的多条消息收成一组（工作队列会发多条）。
 * {@code costMs} 只在工作队列里有意义：消费者按它休眠，用来观察慢消费者不会一次抢走所有消息。
 *
 * @param id       单条消息 id
 * @param batchId  同一次发布的批次 id
 * @param pattern  模式名：simple / work / fanout / direct / topic / headers
 * @param body     业务正文
 * @param costMs   消费者模拟耗时，其它模式为 0
 * @param sentAt   发布时的毫秒时间戳
 */
public record DemoMessage(
        String id,
        String batchId,
        String pattern,
        String body,
        int costMs,
        long sentAt
) {
}
