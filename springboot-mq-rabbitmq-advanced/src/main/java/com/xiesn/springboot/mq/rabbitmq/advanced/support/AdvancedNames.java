package com.xiesn.springboot.mq.rabbitmq.advanced.support;

import java.util.List;

/**
 * #120 的交换机、队列和死信 routing key。
 * <p>
 * 和 #119 一样加了模块前缀。队列参数（死信交换机、最大长度）声明后不能改，
 * 改了要先删掉 broker 上的旧队列，否则启动报 PRECONDITION_FAILED。
 */
public final class AdvancedNames {

    public static final String CONFIRM_EXCHANGE = "learn.120.confirm";
    public static final String DLX = "learn.120.dlx";
    /** 延迟插件交换机，类型是 x-delayed-message，只有插件启用时才声明。 */
    public static final String DELAYED_EXCHANGE = "learn.120.delayed";
    public static final String MISSING_EXCHANGE = "learn.120.missing.exchange";

    public static final String RK_OK = "ok";
    public static final String RK_REJECT = "reject";
    public static final String RK_TTL = "ttl";
    public static final String RK_MAXLEN = "maxlen";
    public static final String RK_DELAY = "delay.ready";
    public static final String RK_RETRY = "retry";
    public static final String RK_PLUGIN = "plugin";

    public static final String CONFIRM_QUEUE = "learn.120.confirm.q";
    public static final String ACK_QUEUE = "learn.120.ack.q";
    public static final String REQUEUE_QUEUE = "learn.120.requeue.q";
    public static final String REJECT_QUEUE = "learn.120.reject.q";
    public static final String REJECT_DLQ = "learn.120.reject.dlq";
    public static final String TTL_QUEUE = "learn.120.ttl.q";
    public static final String TTL_DLQ = "learn.120.ttl.dlq";
    public static final String MAXLEN_QUEUE = "learn.120.maxlen.q";
    public static final String MAXLEN_DLQ = "learn.120.maxlen.dlq";
    public static final String DELAY_HOLD = "learn.120.delay.hold";
    public static final String DELAY_READY = "learn.120.delay.ready";
    public static final String PLUGIN_QUEUE = "learn.120.plugin.q";
    public static final String IDEMPOTENT_QUEUE = "learn.120.idempotent.q";
    public static final String RETRY_QUEUE = "learn.120.retry.q";
    public static final String RETRY_DLQ = "learn.120.retry.dlq";
    /** 重试耗尽后被 ack 丢掉的队列，故意不挂死信。 */
    public static final String RETRY_DROP_QUEUE = "learn.120.retry.drop";

    private AdvancedNames() {
    }

    /**
     * @return 清空时要扫的队列。插件队列可能还没声明
     */
    public static List<String> allQueues() {
        return List.of(
                CONFIRM_QUEUE,
                ACK_QUEUE,
                REQUEUE_QUEUE,
                REJECT_QUEUE,
                REJECT_DLQ,
                TTL_QUEUE,
                TTL_DLQ,
                MAXLEN_QUEUE,
                MAXLEN_DLQ,
                DELAY_HOLD,
                DELAY_READY,
                PLUGIN_QUEUE,
                IDEMPOTENT_QUEUE,
                RETRY_QUEUE,
                RETRY_DLQ,
                RETRY_DROP_QUEUE
        );
    }
}
