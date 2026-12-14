package com.xiesn.springboot.mq.rocketmq.support;

/**
 * 一条已到达监听器的消息。
 *
 * @param caseId          案例名，对应收件箱分区
 * @param body            UTF-8 正文
 * @param msgId           客户端消息号。重投时这个值不变
 * @param keys            业务键，没有则为空串
 * @param tags            Tag，没有则为空串
 * @param queueId         队列号。同一 sharding key 应落到同一队列
 * @param reconsumeTimes  已经重投的次数。第一次投递是 0
 * @param bornTimestamp   生产者出生时间
 * @param receivedAt      监听器开始处理的本地时间
 */
public record Delivery(
        String caseId,
        String body,
        String msgId,
        String keys,
        String tags,
        int queueId,
        int reconsumeTimes,
        long bornTimestamp,
        long receivedAt
) {
}
