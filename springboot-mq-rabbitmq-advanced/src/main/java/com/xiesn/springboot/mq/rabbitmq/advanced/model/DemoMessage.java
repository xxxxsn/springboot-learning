package com.xiesn.springboot.mq.rabbitmq.advanced.model;

/**
 * 可靠性案例的消息体。
 *
 * @param id     这一次投递对应的消息 id。同一业务键重发时 id 不同、bizId 相同
 * @param bizId  业务幂等键。确认、死信案例里也带上，方便在账本里对上
 * @param action apply 正常处理；crash 模拟「业务做了但幂等键还没落库」
 * @param body   正文
 * @param sentAt 发布时的毫秒时间戳，用来算延迟实际等了多久
 */
public record DemoMessage(
        String id,
        String bizId,
        String action,
        String body,
        long sentAt
) {
}
