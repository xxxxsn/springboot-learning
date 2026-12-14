package com.xiesn.springboot.mq.rocketmq.advanced.config;

/**
 * #125 的 Topic 和消费组。
 * <p>死信 Topic 不是在这里声明的。Broker 在重试次数用尽后写到 {@code %DLQ%} 加消费组名。
 * 不要在启动时订阅那个名字，否则 autoCreateTopicEnable 会先建出一个普通 Topic，把真正的死信写乱。</p>
 */
public final class AdvancedTopics {

    /** 并发消费：失败后重投，不挡住同队列的下一条。 */
    public static final String RETRY_CONCURRENT = "rmq125-retry-concurrent";
    public static final String GROUP_RETRY_CONCURRENT = "rmq125-retry-concurrent-group";

    /** 顺序消费：失败后暂停当前队列。 */
    public static final String RETRY_ORDERLY = "rmq125-retry-orderly";
    public static final String GROUP_RETRY_ORDERLY = "rmq125-retry-orderly-group";

    /** 一直失败，直到进入死信。 */
    public static final String DLQ = "rmq125-dlq";
    public static final String GROUP_DLQ = "rmq125-dlq-group";

    /** 从死信抄回来的业务 Topic。原死信组不要自己订阅 %DLQ%。 */
    public static final String REPLAY = "rmq125-dlq-replay";
    public static final String GROUP_REPLAY = "rmq125-replay-group";

    /** 用来观察轨迹的普通消息。 */
    public static final String TRACE = "rmq125-trace";
    public static final String GROUP_TRACE = "rmq125-trace-group";

    /** 同一业务键投递两次，内存幂等只生效一次。 */
    public static final String IDEMPOTENT = "rmq125-idempotent";
    public static final String GROUP_IDEMPOTENT = "rmq125-idempotent-group";

    public static final String CASE_RETRY_CONCURRENT = "retry-concurrent";
    public static final String CASE_RETRY_ORDERLY = "retry-orderly";
    public static final String CASE_DLQ = "dlq";
    public static final String CASE_REPLAY = "dlq-replay";
    public static final String CASE_TRACE = "trace";
    public static final String CASE_IDEMPOTENT = "idempotent";

    /** Broker 死信 Topic 前缀，后面拼消费组。 */
    public static final String DLQ_PREFIX = "%DLQ%";

    private AdvancedTopics() {
    }
}
