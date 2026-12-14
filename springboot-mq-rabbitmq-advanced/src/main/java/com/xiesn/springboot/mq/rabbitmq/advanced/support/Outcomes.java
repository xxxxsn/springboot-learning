package com.xiesn.springboot.mq.rabbitmq.advanced.support;

/**
 * 账本里的处理结果。接口和测试都用这些常量，避免字符串写散。
 */
public final class Outcomes {

    /** 手动 basicAck，业务按成功处理。 */
    public static final String ACKED = "acked";

    /** 第一次失败，basicNack 并且 requeue=true，消息会再次投递。 */
    public static final String NACK_REQUEUE = "nack-requeue";

    /** 重新投递后 basicAck。redelivered 应为 true。 */
    public static final String ACKED_AFTER_REQUEUE = "acked-after-requeue";

    /** 消费者 basicReject(requeue=false)，随后应出现在死信队列。 */
    public static final String REJECTED = "rejected";

    /** 死信队列消费到的消息。deathReason 区分 rejected / expired / maxlen。 */
    public static final String DEAD = "dead-lettered";

    /** TTL 到期后从持有队列死信到业务队列，这就是不装插件时的延迟。 */
    public static final String DELAYED = "delayed";

    /** 延迟插件到点后投递。 */
    public static final String PLUGIN = "plugin-delivered";

    /** 生产者确认案例里，消费者确实拿到了消息。 */
    public static final String CONFIRM_CONSUMED = "confirm-consumed";

    /** 幂等键第一次出现，执行了业务。 */
    public static final String PROCESSED = "processed";

    /** 幂等键已经存在，ack 但不再执行业务。 */
    public static final String DUPLICATE = "duplicate-skipped";

    /** 故意在落幂等键之前失败并重新入队。 */
    public static final String CRASH = "crash-before-record";

    /** 重新投递时发现副作用已经发生过，又执行了一次，然后才补记幂等键。 */
    public static final String CRASH_DONE = "processed-after-crash";

    private Outcomes() {
    }
}
