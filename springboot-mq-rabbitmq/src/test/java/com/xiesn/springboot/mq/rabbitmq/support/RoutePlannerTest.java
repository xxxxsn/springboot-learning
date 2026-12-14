package com.xiesn.springboot.mq.rabbitmq.support;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 绑定规则的本地复刻，不连接 broker。
 */
class RoutePlannerTest {

    /**
     * direct：order/pay 会复制到业务队列和审计队列，未知 key 没有队列。
     */
    @Test
    void direct_shouldCopyToAuditOnlyWhenKeyMatches() {
        assertEquals(List.of(RabbitNames.DIRECT_ORDER_QUEUE, RabbitNames.DIRECT_AUDIT_QUEUE),
                RoutePlanner.direct("order"));
        assertEquals(List.of(RabbitNames.DIRECT_PAY_QUEUE, RabbitNames.DIRECT_AUDIT_QUEUE),
                RoutePlanner.direct("pay"));
        assertTrue(RoutePlanner.direct("stock").isEmpty());
    }

    /**
     * topic 通配：# 可以是零个词，* 必须恰好一个词。
     */
    @Test
    void topic_shouldFollowAmqpWildcards() {
        assertTrue(RoutePlanner.topicMatches("order", "order.#"));
        assertTrue(RoutePlanner.topicMatches("order.created", "order.#"));
        assertTrue(RoutePlanner.topicMatches("order.pay.success", "order.#"));
        assertFalse(RoutePlanner.topicMatches("orders", "order.#"));
        assertFalse(RoutePlanner.topicMatches("pay.created", "order.#"));

        assertTrue(RoutePlanner.topicMatches("order.pay.success", "*.pay.*"));
        assertTrue(RoutePlanner.topicMatches("user.pay.notify", "*.pay.*"));
        assertFalse(RoutePlanner.topicMatches("pay.success", "*.pay.*"));
        assertFalse(RoutePlanner.topicMatches("order.pay.success.extra", "*.pay.*"));

        assertTrue(RoutePlanner.topicMatches("a.b", "#"));
        assertTrue(RoutePlanner.topicMatches("a.b", "a.#.b"));
        assertTrue(RoutePlanner.topicMatches("a.x.y.b", "a.#.b"));
        assertFalse(RoutePlanner.topicMatches("a.x", "a.#.b"));
        assertFalse(RoutePlanner.topicMatches("orderX", "order.*"));
    }

    /**
     * 本模块三条 topic 绑定的组合结果。
     */
    @Test
    void topic_bindingsOfThisModule() {
        assertEquals(List.of(RabbitNames.TOPIC_ORDER_QUEUE, RabbitNames.TOPIC_ALL_QUEUE),
                RoutePlanner.topic("order.created"));
        assertEquals(List.of(
                        RabbitNames.TOPIC_ORDER_QUEUE,
                        RabbitNames.TOPIC_PAY_QUEUE,
                        RabbitNames.TOPIC_ALL_QUEUE),
                RoutePlanner.topic("order.pay.success"));
        assertEquals(List.of(RabbitNames.TOPIC_ALL_QUEUE), RoutePlanner.topic("stock.updated"));
        assertEquals(List.of(RabbitNames.TOPIC_ALL_QUEUE), RoutePlanner.topic("pay.success"));
    }

    /**
     * headers：all 要两个头都对，any 只要一个对。
     */
    @Test
    void headers_shouldDistinguishAllAndAny() {
        assertEquals(List.of(RabbitNames.HEADERS_ALL_QUEUE, RabbitNames.HEADERS_ANY_QUEUE),
                RoutePlanner.headers("pdf", "report"));
        assertEquals(List.of(RabbitNames.HEADERS_ANY_QUEUE), RoutePlanner.headers("pdf", "csv"));
        assertEquals(List.of(RabbitNames.HEADERS_ANY_QUEUE), RoutePlanner.headers("txt", "report"));
        assertTrue(RoutePlanner.headers("txt", "log").isEmpty());
    }
}
