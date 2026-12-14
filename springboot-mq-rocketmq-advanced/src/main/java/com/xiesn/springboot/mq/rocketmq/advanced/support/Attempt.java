package com.xiesn.springboot.mq.rocketmq.advanced.support;

/**
 * 一次消费尝试。失败的尝试也会留下，用来区分「没收到」和「收到后抛异常」。
 *
 * @param caseId         案例名
 * @param body           正文
 * @param msgId          消息号。同一次业务消息的重投 msgId 相同
 * @param reconsumeTimes 这次投递时 Broker 已经记下的重试次数，第一次是 0
 * @param queueId        队列
 * @param receivedAt     监听器看到它的本地时间
 * @param failed         true 表示这次处理抛了异常，消息不会被确认
 */
public record Attempt(
        String caseId,
        String body,
        String msgId,
        int reconsumeTimes,
        int queueId,
        long receivedAt,
        boolean failed
) {
}
