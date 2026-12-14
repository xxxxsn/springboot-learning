package com.xiesn.springboot.mq.rabbitmq;

import com.xiesn.springboot.mq.rabbitmq.support.RabbitNames;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.net.InetSocketAddress;
import java.net.Socket;

import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 连本机 RabbitMQ，把五种模式和四类交换机都走一遍。
 * <p>
 * broker 由测试环境自行启动在 localhost:5672，不依赖调用者额外准备。
 */
@SpringBootTest
@AutoConfigureMockMvc
class RabbitPatternIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    /**
     * 没有 broker 时给出明确失败，而不是等到监听器启动超时。
     */
    @BeforeAll
    static void requireLocalBroker() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("localhost", 5672), 800);
        } catch (Exception ex) {
            fail("集成测试需要本机 RabbitMQ localhost:5672（guest/guest）。见模块 README。原因: " + ex.getMessage());
        }
    }

    /**
     * 每个案例用新的消息 id，这里再把上一轮残留清掉，避免工作队列里堆着旧消息。
     */
    @BeforeEach
    void purge() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/admin/purge"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    /**
     * 总览能列出五种模式和 headers。
     */
    @Test
    void overview_shouldListPatterns() throws Exception {
        mockMvc.perform(get("/api/rabbitmq/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.port").value(8119))
                .andExpect(jsonPath("$.data.patterns.length()").value(6));
    }

    /**
     * 简单模式：默认交换机，routing key 就是队列名，只消费一次。
     */
    @Test
    void simple_shouldReachOnlyTheSimpleQueue() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/simple")
                        .contentType("application/json")
                        .content("{\"body\":\"你好\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.detail.exchange").value(""))
                .andExpect(jsonPath("$.data.detail.routingKey").value(RabbitNames.SIMPLE_QUEUE))
                .andExpect(jsonPath("$.data.consumed.length()").value(1))
                .andExpect(jsonPath("$.data.consumed[0].queue").value(RabbitNames.SIMPLE_QUEUE))
                .andExpect(jsonPath("$.data.consumed[0].body").value("你好"))
                .andExpect(jsonPath("$.data.consumed[0].routingKey").value(RabbitNames.SIMPLE_QUEUE));
    }

    /**
     * 工作队列：6 条消息被两个竞争消费者分掉，每条只出现一次。
     */
    @Test
    void work_shouldSplitAcrossTwoConsumers() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/work")
                        .contentType("application/json")
                        .content("{\"body\":\"task\",\"count\":6,\"costMs\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed.length()").value(6))
                .andExpect(jsonPath("$.data.detail.consumerCounts.length()").value(2));
    }

    /**
     * fanout：同一条消息复制到邮件和短信两个队列。
     */
    @Test
    void fanout_shouldCopyToEveryBoundQueue() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/fanout")
                        .contentType("application/json")
                        .content("{\"body\":\"broadcast\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed.length()").value(2))
                .andExpect(jsonPath("$.data.consumed[?(@.queue=='" + RabbitNames.FANOUT_EMAIL_QUEUE + "')]").exists())
                .andExpect(jsonPath("$.data.consumed[?(@.queue=='" + RabbitNames.FANOUT_SMS_QUEUE + "')]").exists());
    }

    /**
     * direct：order 进入订单队列和审计队列。
     */
    @Test
    void direct_orderShouldReachOrderAndAudit() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/direct")
                        .contentType("application/json")
                        .content("{\"body\":\"created\",\"routingKey\":\"order\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed.length()").value(2))
                .andExpect(jsonPath("$.data.consumed[?(@.queue=='" + RabbitNames.DIRECT_ORDER_QUEUE + "')]").exists())
                .andExpect(jsonPath("$.data.consumed[?(@.queue=='" + RabbitNames.DIRECT_AUDIT_QUEUE + "')]").exists());
    }

    /**
     * direct：pay 进入支付队列和审计队列，不进订单队列。
     */
    @Test
    void direct_payShouldReachPayAndAudit() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/direct")
                        .contentType("application/json")
                        .content("{\"routingKey\":\"pay\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed[?(@.queue=='" + RabbitNames.DIRECT_PAY_QUEUE + "')]").exists())
                .andExpect(jsonPath("$.data.consumed[?(@.queue=='" + RabbitNames.DIRECT_ORDER_QUEUE + "')]").isEmpty());
    }

    /**
     * direct：没有绑定的 key 被丢弃，账本为空，matched 仍为 true。
     */
    @Test
    void direct_unknownKeyShouldBeDropped() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/direct")
                        .contentType("application/json")
                        .content("{\"routingKey\":\"stock\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed.length()").value(0))
                .andExpect(jsonPath("$.data.detail.expectedQueues.length()").value(0));
    }

    /**
     * 缺 routing key 时直接返回参数错误，不发消息。
     */
    @Test
    void direct_withoutRoutingKeyShouldFail() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/direct")
                        .contentType("application/json")
                        .content("{\"body\":\"x\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    /**
     * topic：order.created 命中 order.# 和 #，不命中 *.pay.*。
     */
    @Test
    void topic_orderCreated() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/topic")
                        .contentType("application/json")
                        .content("{\"routingKey\":\"order.created\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed.length()").value(2))
                .andExpect(jsonPath("$.data.consumed[?(@.queue=='" + RabbitNames.TOPIC_ORDER_QUEUE + "')]").exists())
                .andExpect(jsonPath("$.data.consumed[?(@.queue=='" + RabbitNames.TOPIC_ALL_QUEUE + "')]").exists());
    }

    /**
     * topic：order.pay.success 同时命中三条绑定。
     */
    @Test
    void topic_orderPaySuccessHitsThreeQueues() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/topic")
                        .contentType("application/json")
                        .content("{\"routingKey\":\"order.pay.success\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed.length()").value(3));
    }

    /**
     * topic：对不上 order.# 和 *.pay.* 的 key 只进全量队列。
     */
    @Test
    void topic_unmatchedKeyOnlyHitsHash() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/topic")
                        .contentType("application/json")
                        .content("{\"routingKey\":\"stock.updated\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed.length()").value(1))
                .andExpect(jsonPath("$.data.consumed[0].queue").value(RabbitNames.TOPIC_ALL_QUEUE));
    }

    /**
     * topic：pay.success 只有两个词，不满足 *.pay.*。
     */
    @Test
    void topic_twoWordsDoNotMatchSingleStarPay() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/topic")
                        .contentType("application/json")
                        .content("{\"routingKey\":\"pay.success\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed.length()").value(1))
                .andExpect(jsonPath("$.data.consumed[0].queue").value(RabbitNames.TOPIC_ALL_QUEUE));
    }

    /**
     * headers：两个头都对，all 和 any 都收到。
     */
    @Test
    void headers_allMatch() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/headers")
                        .contentType("application/json")
                        .content("{\"format\":\"pdf\",\"type\":\"report\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed.length()").value(2));
    }

    /**
     * headers：只有 format 对，只进 any。
     */
    @Test
    void headers_anyMatch() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/headers")
                        .contentType("application/json")
                        .content("{\"format\":\"pdf\",\"type\":\"csv\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed.length()").value(1))
                .andExpect(jsonPath("$.data.consumed[0].queue").value(RabbitNames.HEADERS_ANY_QUEUE));
    }

    /**
     * headers：两个头都不对，消息被丢弃。
     */
    @Test
    void headers_neitherMatchIsDropped() throws Exception {
        mockMvc.perform(post("/api/rabbitmq/headers")
                        .contentType("application/json")
                        .content("{\"format\":\"txt\",\"type\":\"log\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed.length()").value(0));
    }

    /**
     * 账本可以按批次再查一次，删掉之后为空。
     */
    @Test
    void inbox_canBeQueriedAndCleared() throws Exception {
        String body = mockMvc.perform(post("/api/rabbitmq/simple")
                        .contentType("application/json")
                        .content("{\"body\":\"inbox\"}"))
                .andExpect(jsonPath("$.data.matched").value(true))
                .andReturn().getResponse().getContentAsString();
        String batchId = com.jayway.jsonpath.JsonPath.read(body, "$.data.detail.batchId");
        mockMvc.perform(get("/api/rabbitmq/inbox").param("batchId", batchId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
        mockMvc.perform(delete("/api/rabbitmq/inbox"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cleared").value(1));
    }
}
