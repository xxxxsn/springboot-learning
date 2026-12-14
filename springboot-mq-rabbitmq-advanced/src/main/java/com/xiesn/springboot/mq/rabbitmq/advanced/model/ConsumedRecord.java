package com.xiesn.springboot.mq.rabbitmq.advanced.model;

/**
 * 消费者对一条投递做了什么。一次业务可能有多条记录：先 nack 再 ack，或先拒绝再进死信。
 *
 * @param id          消息 id
 * @param bizId       业务键
 * @param queue       实际队列
 * @param outcome     {@link com.xiesn.springboot.mq.rabbitmq.advanced.support.Outcomes}
 * @param redelivered broker 是否标记这是重新投递
 * @param deathReason x-death 的 reason：rejected、expired、maxlen；不是死信则为 null
 * @param sideEffect  该业务键上已经发生过的副作用次数
 * @param body        正文
 * @param sentAt      发布时刻
 * @param receivedAt  这条记录写下的时刻
 */
public record ConsumedRecord(
        String id,
        String bizId,
        String queue,
        String outcome,
        boolean redelivered,
        String deathReason,
        int sideEffect,
        String body,
        long sentAt,
        long receivedAt
) {
}
