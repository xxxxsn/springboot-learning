package com.xiesn.springboot.mq.rabbitmq.listener;

import com.xiesn.springboot.mq.rabbitmq.model.ConsumedRecord;
import com.xiesn.springboot.mq.rabbitmq.model.DemoMessage;
import com.xiesn.springboot.mq.rabbitmq.support.MessageLedger;
import com.xiesn.springboot.mq.rabbitmq.support.RabbitNames;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

/**
 * 五种模式的消费者。
 * <p>
 * 容器是自动确认：方法正常返回后 broker 才认为这条消息被消费掉。
 * 方法抛异常时配置了不重新入队，消息会被拒绝并丢弃（本模块的队列没有死信交换机）。
 * 所以这里不主动 basicAck / basicNack，失败处理就是让异常冒泡，避免毒消息反复重投。
 */
@Component
public class PatternListener {

    private static final Logger log = LoggerFactory.getLogger(PatternListener.class);

    /** 工作队列单条休眠上限，避免接口被一个很大的 costMs 拖死。 */
    private static final int MAX_COST_MS = 1500;

    private final MessageLedger ledger;

    /**
     * @param ledger 消费账本
     */
    public PatternListener(MessageLedger ledger) {
        this.ledger = ledger;
    }

    /**
     * 简单模式：默认交换机把消息送到唯一队列，这里只有一个消费者，一条消息只会被处理一次。
     *
     * @param message    消息体
     * @param queue      实际队列
     * @param consumer   消费者 tag
     * @param exchange   实际交换机，默认交换机是空字符串
     * @param routingKey 实际 routing key，应等于队列名
     */
    @RabbitListener(queues = RabbitNames.SIMPLE_QUEUE)
    public void onSimple(DemoMessage message,
                         @Header(value = AmqpHeaders.CONSUMER_QUEUE, required = false) String queue,
                         @Header(value = AmqpHeaders.CONSUMER_TAG, required = false) String consumer,
                         @Header(value = AmqpHeaders.RECEIVED_EXCHANGE, required = false) String exchange,
                         @Header(value = AmqpHeaders.RECEIVED_ROUTING_KEY, required = false) String routingKey) {
        record(message, queue, consumer, exchange, routingKey);
    }

    /**
     * 工作队列：同一个队列上 concurrency=2，两条消费者抢消息。
     * prefetch=1（见配置）时，处理得慢的那个手里最多压 1 条，剩下的会分给空闲消费者。
     * 同一条消息仍然只会被其中一个消费者拿到，不会像 fanout 那样复制。
     *
     * @param message    消息体，costMs &gt; 0 时在确认前休眠
     * @param queue      实际队列
     * @param consumer   用来区分两个竞争消费者
     * @param exchange   实际交换机
     * @param routingKey 实际 routing key
     */
    @RabbitListener(queues = RabbitNames.WORK_QUEUE, concurrency = "2")
    public void onWork(DemoMessage message,
                       @Header(value = AmqpHeaders.CONSUMER_QUEUE, required = false) String queue,
                       @Header(value = AmqpHeaders.CONSUMER_TAG, required = false) String consumer,
                       @Header(value = AmqpHeaders.RECEIVED_EXCHANGE, required = false) String exchange,
                       @Header(value = AmqpHeaders.RECEIVED_ROUTING_KEY, required = false) String routingKey) {
        int costMs = Math.min(Math.max(message.costMs(), 0), MAX_COST_MS);
        if (costMs > 0) {
            log.info("[rabbitmq] work 慢消费者开始处理 consumer={} id={} costMs={}", consumer, message.id(), costMs);
            sleep(costMs);
        }
        record(message, queue, consumer, exchange, routingKey);
    }

    /**
     * 发布订阅：fanout 已经把同一条消息复制进邮件队列和短信队列，两个方法参数队列各消费自己的那一份。
     *
     * @param message    消息体
     * @param queue      邮件队列或短信队列
     * @param consumer   消费者 tag
     * @param exchange   fanout 交换机名
     * @param routingKey fanout 不看这个值，发布时传了空字符串
     */
    @RabbitListener(queues = {RabbitNames.FANOUT_EMAIL_QUEUE, RabbitNames.FANOUT_SMS_QUEUE})
    public void onFanout(DemoMessage message,
                         @Header(value = AmqpHeaders.CONSUMER_QUEUE, required = false) String queue,
                         @Header(value = AmqpHeaders.CONSUMER_TAG, required = false) String consumer,
                         @Header(value = AmqpHeaders.RECEIVED_EXCHANGE, required = false) String exchange,
                         @Header(value = AmqpHeaders.RECEIVED_ROUTING_KEY, required = false) String routingKey) {
        record(message, queue, consumer, exchange, routingKey);
    }

    /**
     * 路由模式：direct 按 routing key 相等复制。order 会同时出现在订单队列和审计队列。
     * 没有绑定的 key 到不了这里；本模块没开 mandatory，那种消息在 broker 侧直接丢弃。
     *
     * @param message    消息体
     * @param queue      order / pay / audit
     * @param consumer   消费者 tag
     * @param exchange   direct 交换机
     * @param routingKey order 或 pay
     */
    @RabbitListener(queues = {
            RabbitNames.DIRECT_ORDER_QUEUE,
            RabbitNames.DIRECT_PAY_QUEUE,
            RabbitNames.DIRECT_AUDIT_QUEUE
    })
    public void onDirect(DemoMessage message,
                         @Header(value = AmqpHeaders.CONSUMER_QUEUE, required = false) String queue,
                         @Header(value = AmqpHeaders.CONSUMER_TAG, required = false) String consumer,
                         @Header(value = AmqpHeaders.RECEIVED_EXCHANGE, required = false) String exchange,
                         @Header(value = AmqpHeaders.RECEIVED_ROUTING_KEY, required = false) String routingKey) {
        record(message, queue, consumer, exchange, routingKey);
    }

    /**
     * 主题模式：一条消息可以同时命中多条绑定，每个命中的队列各调用一次本方法。
     * 例如 {@code order.pay.success} 会进 order 队列、pay 队列和全量队列。
     *
     * @param message    消息体
     * @param queue      命中的主题队列
     * @param consumer   消费者 tag
     * @param exchange   topic 交换机
     * @param routingKey 原始 routing key
     */
    @RabbitListener(queues = {
            RabbitNames.TOPIC_ORDER_QUEUE,
            RabbitNames.TOPIC_PAY_QUEUE,
            RabbitNames.TOPIC_ALL_QUEUE
    })
    public void onTopic(DemoMessage message,
                        @Header(value = AmqpHeaders.CONSUMER_QUEUE, required = false) String queue,
                        @Header(value = AmqpHeaders.CONSUMER_TAG, required = false) String consumer,
                        @Header(value = AmqpHeaders.RECEIVED_EXCHANGE, required = false) String exchange,
                        @Header(value = AmqpHeaders.RECEIVED_ROUTING_KEY, required = false) String routingKey) {
        record(message, queue, consumer, exchange, routingKey);
    }

    /**
     * 头交换机：routing key 不参与匹配。all 队列和 any 队列谁收到了，取决于 format / type 两个头。
     *
     * @param message    消息体
     * @param queue      headers.all 或 headers.any
     * @param consumer   消费者 tag
     * @param exchange   headers 交换机
     * @param routingKey 发布时固定传空字符串
     */
    @RabbitListener(queues = {RabbitNames.HEADERS_ALL_QUEUE, RabbitNames.HEADERS_ANY_QUEUE})
    public void onHeaders(DemoMessage message,
                          @Header(value = AmqpHeaders.CONSUMER_QUEUE, required = false) String queue,
                          @Header(value = AmqpHeaders.CONSUMER_TAG, required = false) String consumer,
                          @Header(value = AmqpHeaders.RECEIVED_EXCHANGE, required = false) String exchange,
                          @Header(value = AmqpHeaders.RECEIVED_ROUTING_KEY, required = false) String routingKey) {
        record(message, queue, consumer, exchange, routingKey);
    }

    private void record(DemoMessage message, String queue, String consumer, String exchange, String routingKey) {
        ledger.add(new ConsumedRecord(
                message.id(),
                message.batchId(),
                message.pattern(),
                queue,
                consumer,
                exchange == null ? "" : exchange,
                routingKey == null ? "" : routingKey,
                message.body(),
                System.currentTimeMillis()
        ));
    }

    private static void sleep(int costMs) {
        try {
            Thread.sleep(costMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("[rabbitmq] work 消费者休眠被中断");
        }
    }
}
