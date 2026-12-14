package com.xiesn.springboot.mq.rabbitmq.support;

import java.util.ArrayList;
import java.util.List;

/**
 * 按本模块的绑定规则，预先算出一条消息应该进哪些队列。
 * <p>
 * 这是 AMQP topic / headers / direct 规则的本地复刻，只为了让接口能对照「预期队列」和「实际消费」。
 * 真正拷贝消息的是 broker。集成测试会断言两边一致。
 * <p>
 * 交换机的共同点：一条消息可以复制到每一个匹配的队列，不是只挑一个。
 * 多个消费者抢同一个队列才是工作队列，那是队列上的竞争，不是交换机的复制。
 */
public final class RoutePlanner {

    private RoutePlanner() {
    }

    /**
     * 简单模式只进默认交换机上的那一个队列。
     *
     * @return 队列
     */
    public static List<String> simple() {
        return List.of(RabbitNames.SIMPLE_QUEUE);
    }

    /**
     * 工作队列也只有一个队列，多个消费者再来抢。
     *
     * @return 队列
     */
    public static List<String> work() {
        return List.of(RabbitNames.WORK_QUEUE);
    }

    /**
     * fanout 忽略 routing key，每个绑定队列一份。
     *
     * @return 邮件队列和短信队列
     */
    public static List<String> fanout() {
        return List.of(RabbitNames.FANOUT_EMAIL_QUEUE, RabbitNames.FANOUT_SMS_QUEUE);
    }

    /**
     * direct：routing key 整段相等才复制。审计队列同时绑了 order 和 pay。
     *
     * @param routingKey routing key，不认识的 key 返回空列表（broker 会丢弃）
     * @return 应到达的队列
     */
    public static List<String> direct(String routingKey) {
        List<String> queues = new ArrayList<>();
        if (RabbitNames.RK_ORDER.equals(routingKey)) {
            queues.add(RabbitNames.DIRECT_ORDER_QUEUE);
            queues.add(RabbitNames.DIRECT_AUDIT_QUEUE);
        } else if (RabbitNames.RK_PAY.equals(routingKey)) {
            queues.add(RabbitNames.DIRECT_PAY_QUEUE);
            queues.add(RabbitNames.DIRECT_AUDIT_QUEUE);
        }
        return List.copyOf(queues);
    }

    /**
     * topic：{@code order.#}、{@code *.pay.*}、{@code #} 三条绑定可以同时命中。
     *
     * @param routingKey 点分 routing key
     * @return 应到达的队列，至少包含全量队列（{@code #} 总是命中）
     */
    public static List<String> topic(String routingKey) {
        List<String> queues = new ArrayList<>();
        if (topicMatches(routingKey, RabbitNames.TOPIC_ORDER_PATTERN)) {
            queues.add(RabbitNames.TOPIC_ORDER_QUEUE);
        }
        if (topicMatches(routingKey, RabbitNames.TOPIC_PAY_PATTERN)) {
            queues.add(RabbitNames.TOPIC_PAY_QUEUE);
        }
        if (topicMatches(routingKey, RabbitNames.TOPIC_ALL_PATTERN)) {
            queues.add(RabbitNames.TOPIC_ALL_QUEUE);
        }
        return List.copyOf(queues);
    }

    /**
     * headers 不看 routing key。all 要两个头都等于约定值，any 只要有一个对上。
     *
     * @param format format 头
     * @param type   type 头
     * @return 应到达的队列，可能为空
     */
    public static List<String> headers(String format, String type) {
        boolean pdf = RabbitNames.HEADER_FORMAT_PDF.equals(format);
        boolean report = RabbitNames.HEADER_TYPE_REPORT.equals(type);
        List<String> queues = new ArrayList<>();
        if (pdf && report) {
            queues.add(RabbitNames.HEADERS_ALL_QUEUE);
        }
        if (pdf || report) {
            queues.add(RabbitNames.HEADERS_ANY_QUEUE);
        }
        return List.copyOf(queues);
    }

    /**
     * AMQP topic 匹配。{@code *} 恰好一个词，{@code #} 零个或多个词，其它词必须相等。
     * {@code *} 和 {@code #} 只有在单独成词时才是通配符。
     *
     * @param routingKey 实际 routing key，null 当空串
     * @param pattern    绑定模式
     * @return 是否命中
     */
    public static boolean topicMatches(String routingKey, String pattern) {
        String[] words = splitWords(routingKey);
        String[] tokens = splitWords(pattern);
        return matchFrom(words, tokens, 0, 0);
    }

    private static String[] splitWords(String value) {
        if (value == null || value.isEmpty()) {
            return new String[0];
        }
        return value.split("\\.", -1);
    }

    private static boolean matchFrom(String[] words, String[] tokens, int wordIndex, int tokenIndex) {
        if (tokenIndex == tokens.length) {
            return wordIndex == words.length;
        }
        String token = tokens[tokenIndex];
        if ("#".equals(token)) {
            if (tokenIndex == tokens.length - 1) {
                return true;
            }
            for (int nextWord = wordIndex; nextWord <= words.length; nextWord++) {
                if (matchFrom(words, tokens, nextWord, tokenIndex + 1)) {
                    return true;
                }
            }
            return false;
        }
        if (wordIndex == words.length) {
            return false;
        }
        if ("*".equals(token) || token.equals(words[wordIndex])) {
            return matchFrom(words, tokens, wordIndex + 1, tokenIndex + 1);
        }
        return false;
    }
}
