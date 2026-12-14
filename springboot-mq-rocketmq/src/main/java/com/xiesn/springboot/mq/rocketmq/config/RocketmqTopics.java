package com.xiesn.springboot.mq.rocketmq.config;

/**
 * #124 的 Topic 与消费组。
 * <p>每个案例单独 Topic，避免 Tag、SQL、顺序和定时消息串到同一个收件箱。
 * 消费组在集群内必须唯一；同一个 Topic 用不同组才能做「过滤对照」。</p>
 */
public final class RocketmqTopics {

    /** 同步发送的普通消息。 */
    public static final String SYNC = "rmq124-sync";
    public static final String GROUP_SYNC = "rmq124-sync-group";

    /** 异步发送。回调成功不等于已经消费。 */
    public static final String ASYNC = "rmq124-async";
    public static final String GROUP_ASYNC = "rmq124-async-group";

    /** 单向发送。没有 SendResult，Broker 没收到也不会重试。 */
    public static final String ONEWAY = "rmq124-oneway";
    public static final String GROUP_ONEWAY = "rmq124-oneway-group";

    /** Tag 过滤。三个组订阅同一 Topic 的不同表达式。 */
    public static final String TAG = "rmq124-tag";
    public static final String GROUP_TAG_PAID = "rmq124-tag-paid";
    public static final String GROUP_TAG_CANCEL = "rmq124-tag-cancel";
    public static final String GROUP_TAG_ALL = "rmq124-tag-all";

    /** SQL92 过滤。Broker 必须 enablePropertyFilter=true。 */
    public static final String SQL = "rmq124-sql";
    public static final String GROUP_SQL_HIGH = "rmq124-sql-high";
    public static final String GROUP_SQL_LOW = "rmq124-sql-low";

    /** 同一 sharding key 的顺序消费。 */
    public static final String ORDERLY = "rmq124-orderly";
    public static final String GROUP_ORDERLY = "rmq124-orderly-group";

    /** 同一 sharding key，但消费端是并发，用来对照顺序被打乱。 */
    public static final String CONCURRENT = "rmq124-concurrent";
    public static final String GROUP_CONCURRENT = "rmq124-concurrent-group";

    /** 延迟级别。1 级在默认 messageDelayLevel 里是 1 秒。 */
    public static final String DELAY_LEVEL = "rmq124-delay-level";
    public static final String GROUP_DELAY_LEVEL = "rmq124-delay-level-group";

    /** RocketMQ 5 任意延迟秒数，不是 18 个固定级别。 */
    public static final String DELAY_SECONDS = "rmq124-delay-seconds";
    public static final String GROUP_DELAY_SECONDS = "rmq124-delay-seconds-group";

    /** 批量发送。消费者仍按单条回调。 */
    public static final String BATCH = "rmq124-batch";
    public static final String GROUP_BATCH = "rmq124-batch-group";

    /** 事务消息提交后才可见。 */
    public static final String TX = "rmq124-tx";
    public static final String GROUP_TX = "rmq124-tx-group";

    /** 请求-响应。消费者返回值会作为回复。 */
    public static final String RPC = "rmq124-rpc";
    public static final String GROUP_RPC = "rmq124-rpc-group";

    public static final String CASE_SYNC = "sync";
    public static final String CASE_ASYNC = "async";
    public static final String CASE_ONEWAY = "oneway";
    public static final String CASE_TAG_PAID = "tag-paid";
    public static final String CASE_TAG_CANCEL = "tag-cancel";
    public static final String CASE_TAG_ALL = "tag-all";
    public static final String CASE_SQL_HIGH = "sql-high";
    public static final String CASE_SQL_LOW = "sql-low";
    public static final String CASE_ORDERLY = "orderly";
    public static final String CASE_CONCURRENT = "concurrent";
    public static final String CASE_DELAY_LEVEL = "delay-level";
    public static final String CASE_DELAY_SECONDS = "delay-seconds";
    public static final String CASE_BATCH = "batch";
    public static final String CASE_TX = "transaction";
    public static final String CASE_RPC = "rpc";

    private RocketmqTopics() {
    }
}
