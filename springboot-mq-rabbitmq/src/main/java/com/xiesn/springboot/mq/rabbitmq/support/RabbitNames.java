package com.xiesn.springboot.mq.rabbitmq.support;

import java.util.List;

/**
 * #119 的交换机、队列、routing key 名字。
 * <p>
 * 全部用 {@code learn.119.} 前缀，避免和 #120 或别的模块抢同一个 broker 上的队列。
 * 队列参数一旦声明就不能改；改了参数要先在 broker 里删掉旧队列，否则会 PRECONDITION_FAILED。
 */
public final class RabbitNames {

    /** 默认交换机的名字就是空字符串，类型等价于 direct，且每个队列都用队列名做 routing key 绑上了。 */
    public static final String DEFAULT_EXCHANGE = "";

    public static final String SIMPLE_QUEUE = "learn.119.simple";
    public static final String WORK_QUEUE = "learn.119.work";

    public static final String FANOUT_EXCHANGE = "learn.119.fanout";
    public static final String FANOUT_EMAIL_QUEUE = "learn.119.fanout.email";
    public static final String FANOUT_SMS_QUEUE = "learn.119.fanout.sms";

    public static final String DIRECT_EXCHANGE = "learn.119.direct";
    public static final String DIRECT_ORDER_QUEUE = "learn.119.direct.order";
    public static final String DIRECT_PAY_QUEUE = "learn.119.direct.pay";
    public static final String DIRECT_AUDIT_QUEUE = "learn.119.direct.audit";
    public static final String RK_ORDER = "order";
    public static final String RK_PAY = "pay";

    public static final String TOPIC_EXCHANGE = "learn.119.topic";
    public static final String TOPIC_ORDER_QUEUE = "learn.119.topic.order";
    public static final String TOPIC_PAY_QUEUE = "learn.119.topic.pay";
    public static final String TOPIC_ALL_QUEUE = "learn.119.topic.all";
    /** {@code order.#}：order 以及 order 后面任意多层。 */
    public static final String TOPIC_ORDER_PATTERN = "order.#";
    /** {@code *.pay.*}：恰好三个词，中间是 pay。 */
    public static final String TOPIC_PAY_PATTERN = "*.pay.*";
    /** {@code #}：零个或多个词，等于全收。 */
    public static final String TOPIC_ALL_PATTERN = "#";

    public static final String HEADERS_EXCHANGE = "learn.119.headers";
    public static final String HEADERS_ALL_QUEUE = "learn.119.headers.all";
    public static final String HEADERS_ANY_QUEUE = "learn.119.headers.any";
    public static final String HEADER_FORMAT = "format";
    public static final String HEADER_TYPE = "type";
    public static final String HEADER_FORMAT_PDF = "pdf";
    public static final String HEADER_TYPE_REPORT = "report";

    private RabbitNames() {
    }

    /**
     * 测试和清空接口要扫过的全部队列。
     *
     * @return 队列名
     */
    public static List<String> allQueues() {
        return List.of(
                SIMPLE_QUEUE,
                WORK_QUEUE,
                FANOUT_EMAIL_QUEUE,
                FANOUT_SMS_QUEUE,
                DIRECT_ORDER_QUEUE,
                DIRECT_PAY_QUEUE,
                DIRECT_AUDIT_QUEUE,
                TOPIC_ORDER_QUEUE,
                TOPIC_PAY_QUEUE,
                TOPIC_ALL_QUEUE,
                HEADERS_ALL_QUEUE,
                HEADERS_ANY_QUEUE
        );
    }
}
