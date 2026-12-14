package com.xiesn.springboot.mq.rabbitmq.service;

import com.xiesn.springboot.mq.rabbitmq.model.CaseResult;
import com.xiesn.springboot.mq.rabbitmq.model.ConsumedRecord;
import com.xiesn.springboot.mq.rabbitmq.model.DemoMessage;
import com.xiesn.springboot.mq.rabbitmq.support.MessageLedger;
import com.xiesn.springboot.mq.rabbitmq.support.RabbitNames;
import com.xiesn.springboot.mq.rabbitmq.support.RoutePlanner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 按模式发布消息，并等到消费者记账后返回对照结果。
 * <p>
 * 本模块没有打开 publisher confirm，也没有 mandatory。
 * 发布调用返回只说明客户端把指令交给了 broker；路由失败（没有绑定）时消息被静默丢弃。
 * 怎么确认 broker 收下、怎么把无法路由的消息退回来，见 #120。
 */
@Service
public class PatternPublisher {

    private static final Logger log = LoggerFactory.getLogger(PatternPublisher.class);

    private static final Duration POSITIVE_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration NEGATIVE_WAIT = Duration.ofMillis(700);

    private static final String SIMPLE = """
            简单模式走默认交换机（名字是空字符串，行为等价于 direct）。每个队列都隐式绑定了「routing key = 队列名」。
            消息只进入这一个队列，由一个消费者处理。没有匹配队列时，因为没开 mandatory，broker 会直接丢弃，发布端看不出来。""";

    private static final String WORK = """
            工作队列仍然只有一个队列，但监听器开了两个竞争消费者，prefetch=1。
            同一条消息只会被其中一个消费者确认，不会复制。处理得慢的消费者手里最多压住 1 条，其余消息分给空闲的那个。
            costMs 用来把其中的处理故意拖慢，响应里的 consumerCounts 可以看出两边各拿了多少。""";

    private static final String FANOUT = """
            发布订阅使用 fanout 交换机。routing key 被忽略，每一个绑定队列都得到一份副本。
            本案例是邮件队列和短信队列各一份，所以同一条消息会被消费两次，队列名不同。""";

    private static final String DIRECT = """
            路由模式使用 direct 交换机，routing key 必须整段相等。
            order 队列只绑 order，pay 队列只绑 pay，审计队列两个 key 都绑了，所以 order 或 pay 都会复制一份到审计队列。
            不认识的 key 没有任何绑定。本模块未开 mandatory，这条消息会被 broker 丢弃，账本里看不到。""";

    private static final String TOPIC = """
            主题模式使用 topic 交换机。* 恰好匹配一个词，# 匹配零个或多个词。
            order.# 收 order 以及 order 后面任意层；*.pay.* 只收恰好三个词且中间是 pay；# 收全部。
            一条消息可以同时命中多条绑定，每个命中队列一份。例如 order.pay.success 会进入订单、支付和全量三个队列。""";

    private static final String HEADERS = """
            头交换机不看 routing key（这里固定发空字符串），只比较消息头。
            headers.all 的绑定是 x-match=all，要求 format=pdf 且 type=report。
            headers.any 的绑定是 x-match=any，format=pdf 或 type=report 有一个对上就收。
            两个头都不对时，没有任何队列匹配，消息被丢弃。""";

    private final RabbitTemplate rabbitTemplate;
    private final MessageLedger ledger;

    /**
     * @param rabbitTemplate Boot 自动配置的模板，已挂上 JSON 转换器
     * @param ledger         消费账本
     */
    public PatternPublisher(RabbitTemplate rabbitTemplate, MessageLedger ledger) {
        this.rabbitTemplate = rabbitTemplate;
        this.ledger = ledger;
    }

    /**
     * 简单模式：向默认交换机发布，routing key 用队列名。
     *
     * @param body 正文
     * @return 预期队列与实际消费
     */
    public CaseResult simple(String body) {
        return publishOne("simple", SIMPLE, RabbitNames.DEFAULT_EXCHANGE, RabbitNames.SIMPLE_QUEUE,
                body, 0, RoutePlanner.simple());
    }

    /**
     * 工作队列：连续发布多条到同一个队列，看两个消费者是否都拿到了消息。
     *
     * @param body   正文
     * @param count  条数，调用方应已限制在 1～20
     * @param costMs 每条的模拟耗时，0 表示尽快确认
     * @return 各消费者拿到的条数
     */
    public CaseResult work(String body, int count, int costMs) {
        String batchId = newId();
        for (int i = 0; i < count; i++) {
            DemoMessage message = newMessage(newId(), batchId, "work", body, costMs);
            send(RabbitNames.DEFAULT_EXCHANGE, RabbitNames.WORK_QUEUE, message, null, null);
        }
        Duration timeout = POSITIVE_TIMEOUT.plusMillis((long) costMs * count);
        List<ConsumedRecord> consumed = awaitCount(batchId, count, timeout);
        Map<String, Long> consumerCounts = consumed.stream()
                .collect(Collectors.groupingBy(record -> record.consumer() == null ? "?" : record.consumer(),
                        LinkedHashMap::new, Collectors.counting()));
        boolean matched = consumed.size() == count && consumerCounts.size() >= 2;
        Map<String, Object> detail = baseDetail("work", RabbitNames.DEFAULT_EXCHANGE, RabbitNames.WORK_QUEUE,
                RoutePlanner.work(), batchId);
        detail.put("count", count);
        detail.put("costMs", costMs);
        detail.put("consumerCounts", consumerCounts);
        logResult("work", batchId, matched, consumed);
        return new CaseResult("work", WORK, matched, detail, consumed);
    }

    /**
     * fanout：routing key 传空字符串，两个订阅队列都应收到。
     *
     * @param body 正文
     * @return 邮件、短信各一条
     */
    public CaseResult fanout(String body) {
        return publishOne("fanout", FANOUT, RabbitNames.FANOUT_EXCHANGE, "", body, 0, RoutePlanner.fanout());
    }

    /**
     * direct：按 routing key 路由。未知 key 的预期队列为空。
     *
     * @param body       正文
     * @param routingKey order、pay 或其它
     * @return 实际命中的队列
     */
    public CaseResult direct(String body, String routingKey) {
        return publishOne("direct", DIRECT, RabbitNames.DIRECT_EXCHANGE, routingKey, body, 0,
                RoutePlanner.direct(routingKey));
    }

    /**
     * topic：用本地复刻的通配规则给出预期队列，再和 broker 的实际投递对照。
     *
     * @param body       正文
     * @param routingKey 点分 key，例如 order.created、order.pay.success
     * @return 实际命中的队列
     */
    public CaseResult topic(String body, String routingKey) {
        return publishOne("topic", TOPIC, RabbitNames.TOPIC_EXCHANGE, routingKey, body, 0,
                RoutePlanner.topic(routingKey));
    }

    /**
     * headers：把 format、type 写进消息头。routing key 不参与匹配。
     *
     * @param body   正文
     * @param format format 头
     * @param type   type 头
     * @return all / any 的命中情况
     */
    public CaseResult headers(String body, String format, String type) {
        String batchId = newId();
        DemoMessage message = newMessage(batchId, batchId, "headers", body, 0);
        send(RabbitNames.HEADERS_EXCHANGE, "", message, format, type);
        List<String> expected = RoutePlanner.headers(format, type);
        List<ConsumedRecord> consumed = awaitQueues(batchId, expected, POSITIVE_TIMEOUT);
        boolean matched = sameQueues(expected, consumed);
        Map<String, Object> detail = baseDetail("headers", RabbitNames.HEADERS_EXCHANGE, "", expected, batchId);
        detail.put("format", format);
        detail.put("type", type);
        detail.put("actualQueues", queuesOf(consumed));
        logResult("headers", batchId, matched, consumed);
        return new CaseResult("headers", HEADERS, matched, detail, consumed);
    }

    private CaseResult publishOne(String pattern, String explanation, String exchange, String routingKey,
                                  String body, int costMs, List<String> expected) {
        String batchId = newId();
        DemoMessage message = newMessage(batchId, batchId, pattern, body, costMs);
        send(exchange, routingKey, message, null, null);
        List<ConsumedRecord> consumed = awaitQueues(batchId, expected, POSITIVE_TIMEOUT);
        boolean matched = sameQueues(expected, consumed);
        Map<String, Object> detail = baseDetail(pattern, exchange, routingKey, expected, batchId);
        detail.put("actualQueues", queuesOf(consumed));
        logResult(pattern, batchId, matched, consumed);
        return new CaseResult(pattern, explanation, matched, detail, consumed);
    }

    private void send(String exchange, String routingKey, DemoMessage message, String format, String type) {
        log.info("[rabbitmq] publish pattern={} exchange={} routingKey={} id={} batch={}",
                message.pattern(), exchange.isEmpty() ? "(default)" : exchange, routingKey,
                message.id(), message.batchId());
        rabbitTemplate.convertAndSend(exchange, routingKey, message, amqpMessage -> {
            amqpMessage.getMessageProperties().setMessageId(message.id());
            amqpMessage.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            if (format != null) {
                amqpMessage.getMessageProperties().setHeader(RabbitNames.HEADER_FORMAT, format);
            }
            if (type != null) {
                amqpMessage.getMessageProperties().setHeader(RabbitNames.HEADER_TYPE, type);
            }
            return amqpMessage;
        });
    }

    private List<ConsumedRecord> awaitQueues(String batchId, List<String> expected, Duration timeout) {
        if (expected.isEmpty()) {
            sleepQuiet(NEGATIVE_WAIT.toMillis());
            return ledger.findByBatch(batchId);
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            List<ConsumedRecord> current = ledger.findByBatch(batchId);
            if (sameQueues(expected, current)) {
                sleepQuiet(200);
                List<ConsumedRecord> settled = ledger.findByBatch(batchId);
                if (sameQueues(expected, settled)) {
                    return settled;
                }
            }
            sleepQuiet(40);
        }
        return ledger.findByBatch(batchId);
    }

    private List<ConsumedRecord> awaitCount(String batchId, int count, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (ledger.findByBatch(batchId).size() >= count) {
                sleepQuiet(200);
                return ledger.findByBatch(batchId);
            }
            sleepQuiet(40);
        }
        return ledger.findByBatch(batchId);
    }

    private static boolean sameQueues(List<String> expected, List<ConsumedRecord> consumed) {
        List<String> actual = new ArrayList<>(queuesOf(consumed));
        List<String> wanted = new ArrayList<>(expected);
        actual.sort(String::compareTo);
        wanted.sort(String::compareTo);
        return actual.equals(wanted);
    }

    private static List<String> queuesOf(List<ConsumedRecord> consumed) {
        return consumed.stream().map(ConsumedRecord::queue).toList();
    }

    private static Map<String, Object> baseDetail(String pattern, String exchange, String routingKey,
                                                  List<String> expected, String batchId) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("pattern", pattern);
        detail.put("exchange", exchange);
        detail.put("routingKey", routingKey);
        detail.put("expectedQueues", expected);
        detail.put("batchId", batchId);
        detail.put("note", expected.isEmpty()
                ? "没有队列匹配。未开启 mandatory，broker 丢弃该消息，发布方法本身不会失败。"
                : "交换机按绑定把消息复制到每一个匹配队列；同一队列上的多个消费者才会竞争。");
        return detail;
    }

    private static DemoMessage newMessage(String id, String batchId, String pattern, String body, int costMs) {
        return new DemoMessage(id, batchId, pattern, body, costMs, System.currentTimeMillis());
    }

    private static String newId() {
        return UUID.randomUUID().toString();
    }

    private static void logResult(String pattern, String batchId, boolean matched, List<ConsumedRecord> consumed) {
        if (matched) {
            log.info("[rabbitmq] done pattern={} batch={} queues={}", pattern, batchId, queuesOf(consumed));
            return;
        }
        log.warn("[rabbitmq] mismatch pattern={} batch={} queues={}", pattern, batchId, queuesOf(consumed));
    }

    private static void sleepQuiet(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
