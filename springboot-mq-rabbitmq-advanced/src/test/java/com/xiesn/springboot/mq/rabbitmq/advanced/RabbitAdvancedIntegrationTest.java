package com.xiesn.springboot.mq.rabbitmq.advanced;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.net.InetSocketAddress;
import java.net.Socket;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 连本机 RabbitMQ，把确认、死信、延迟、幂等都跑一遍。
 * 缺交换机的案例放在最后，避免它关掉 channel 之后影响别的用例。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RabbitAdvancedIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    /**
     * broker 由当前环境启动在 localhost:5672。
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
     * 清队列和内存幂等表，避免上一个案例的死信或业务键串进来。
     */
    @BeforeEach
    void purge() throws Exception {
        mockMvc.perform(post("/api/rabbitmq-advanced/admin/purge"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    /**
     * 总览包含插件状态。本环境装了延迟插件时应为 true。
     */
    @Test
    @Order(1)
    void overview_shouldExposePluginStatus() throws Exception {
        mockMvc.perform(get("/api/rabbitmq-advanced/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.port").value(8120))
                .andExpect(jsonPath("$.data.pluginEnabled").value(true))
                .andExpect(jsonPath("$.data.cases.length()").value(16));
    }

    /**
     * 路由成功：confirm ack，并且消费者收到。
     */
    @Test
    @Order(2)
    void confirmAck_shouldAckAndBeConsumed() throws Exception {
        mockMvc.perform(json("/confirm/ack", "{\"body\":\"ok\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.detail.confirm.ack").value(true))
                .andExpect(jsonPath("$.data.detail.confirm.returned").value(false))
                .andExpect(jsonPath("$.data.consumed[?(@.outcome=='confirm-consumed')]").exists());
    }

    /**
     * 没有绑定：消息被退回，confirm 仍然是 ack，消费者看不到。
     */
    @Test
    @Order(3)
    void confirmUnroutable_shouldReturnAndStillAck() throws Exception {
        mockMvc.perform(json("/confirm/unroutable", "{\"body\":\"nowhere\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.detail.confirm.ack").value(true))
                .andExpect(jsonPath("$.data.detail.confirm.returned").value(true))
                .andExpect(jsonPath("$.data.detail.confirm.replyText").value("NO_ROUTE"))
                .andExpect(jsonPath("$.data.consumed.length()").value(0));
    }

    /**
     * 手动 ack。生产者 confirm 和消费者 ack 都要有。
     */
    @Test
    @Order(4)
    void manualAck_shouldAckAfterHandling() throws Exception {
        mockMvc.perform(json("/ack", "{\"body\":\"ack\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.detail.confirm.ack").value(true))
                .andExpect(jsonPath("$.data.consumed[?(@.outcome=='acked')]").exists());
    }

    /**
     * 第一次 nack 重新入队，第二次 ack 且 redelivered=true。
     */
    @Test
    @Order(5)
    void nackRequeue_shouldRedeliverThenAck() throws Exception {
        mockMvc.perform(json("/nack-requeue", "{\"body\":\"retry-once\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed[?(@.outcome=='nack-requeue')]").exists())
                .andExpect(jsonPath("$.data.consumed[?(@.outcome=='acked-after-requeue' && @.redelivered==true)]").exists());
    }

    /**
     * 拒绝后死信，reason=rejected。
     */
    @Test
    @Order(6)
    void reject_shouldDeadLetterAsRejected() throws Exception {
        mockMvc.perform(json("/reject", "{\"body\":\"no\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed[?(@.outcome=='rejected')]").exists())
                .andExpect(jsonPath("$.data.consumed[?(@.outcome=='dead-lettered' && @.deathReason=='rejected')]").exists());
    }

    /**
     * TTL 到期进死信，到达时间不早于设置的过期时间。
     */
    @Test
    @Order(7)
    void ttl_shouldExpireIntoDlq() throws Exception {
        MvcResult result = mockMvc.perform(json("/dlq/ttl", "{\"delayMs\":800}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed[?(@.deathReason=='expired')]").exists())
                .andReturn();
        assertElapsedAtLeast(result, "$.data.detail.elapsedMs", 550);
    }

    /**
     * 第二条消息把第一条以 maxlen 挤进死信，队列里还留着 1 条。
     */
    @Test
    @Order(8)
    void maxlen_shouldDeadLetterTheHead() throws Exception {
        mockMvc.perform(json("/dlq/maxlen", "{\"body\":\"overflow\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed[?(@.deathReason=='maxlen')]").exists())
                .andExpect(jsonPath("$.data.detail.queueDepth").value(1));
    }

    /**
     * 单条 TTL 延迟：过期后到达业务队列，reason 仍是 expired。
     */
    @Test
    @Order(9)
    void delayTtl_shouldArriveAfterExpiration() throws Exception {
        MvcResult result = mockMvc.perform(json("/delay/ttl", "{\"delayMs\":800,\"body\":\"later\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.consumed[?(@.outcome=='delayed' && @.deathReason=='expired')]").exists())
                .andReturn();
        assertElapsedAtLeast(result, "$.data.detail.elapsedMs", 550);
    }

    /**
     * 队头阻塞：后发的 300ms 也要等前面的 1800ms。
     */
    @Test
    @Order(10)
    void delayTtlHead_shouldBlockTheShorterMessage() throws Exception {
        MvcResult result = mockMvc.perform(json("/delay/ttl-head", "{\"body\":\"hol\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.detail.headOfLine").value(true))
                .andReturn();
        assertElapsedAtLeast(result, "$.data.detail.fastElapsedMs", 1400);
    }

    /**
     * 插件按 x-delay 延迟，单条消息不会提前到达。
     */
    @Test
    @Order(11)
    void pluginDelay_shouldWaitForXDelay() throws Exception {
        MvcResult result = mockMvc.perform(json("/delay/plugin", "{\"delayMs\":800,\"body\":\"plugin\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.detail.pluginEnabled").value(true))
                .andExpect(jsonPath("$.data.consumed[?(@.outcome=='plugin-delivered')]").exists())
                .andReturn();
        assertElapsedAtLeast(result, "$.data.detail.elapsedMs", 550);
    }

    /**
     * 插件没有队头阻塞：300ms 那条比先发的 1800ms 先到。
     */
    @Test
    @Order(12)
    void pluginContrast_shouldDeliverTheShorterDelayFirst() throws Exception {
        MvcResult result = mockMvc.perform(json("/delay/plugin-contrast", "{\"body\":\"order\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.detail.headOfLine").value(false))
                .andReturn();
        String body = result.getResponse().getContentAsString();
        Number fast = JsonPath.read(body, "$.data.detail.fastElapsedMs");
        Number slow = JsonPath.read(body, "$.data.detail.slowElapsedMs");
        assertTrue(fast.longValue() < 1200, "短延迟被堵住了 fast=" + fast + " slow=" + slow);
        assertTrue(fast.longValue() < slow.longValue(), "短延迟没有先到 fast=" + fast + " slow=" + slow);
    }

    /**
     * 同一业务键两次发布，副作用只有 1 次。
     */
    @Test
    @Order(13)
    void idempotent_shouldSkipTheDuplicate() throws Exception {
        mockMvc.perform(json("/idempotent", "{\"bizId\":\"order-1\",\"body\":\"pay\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.detail.sideEffect").value(1))
                .andExpect(jsonPath("$.data.consumed[?(@.outcome=='processed')]").exists())
                .andExpect(jsonPath("$.data.consumed[?(@.outcome=='duplicate-skipped')]").exists());
    }

    /**
     * 没落幂等键就重投，副作用变成 2；补记之后再次发布会被跳过。
     */
    @Test
    @Order(14)
    void idempotentCrash_shouldApplySideEffectTwiceThenSkip() throws Exception {
        mockMvc.perform(json("/idempotent/crash", "{\"bizId\":\"order-crash\",\"body\":\"pay\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.detail.sideEffect").value(2))
                .andExpect(jsonPath("$.data.consumed[?(@.outcome=='crash-before-record')]").exists())
                .andExpect(jsonPath("$.data.consumed[?(@.outcome=='processed-after-crash')]").exists())
                .andExpect(jsonPath("$.data.consumed[?(@.outcome=='duplicate-skipped')]").exists());
    }

    /**
     * 重试 3 次后死信。生产者 confirm 已经是 ack。
     */
    @Test
    @Order(15)
    void retry_shouldDeadLetterAfterThreeAttempts() throws Exception {
        mockMvc.perform(json("/retry", "{\"body\":\"boom\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.detail.confirm.ack").value(true))
                .andExpect(jsonPath("$.data.detail.attempts").value(3))
                .andExpect(jsonPath("$.data.consumed[?(@.deathReason=='rejected')]").exists());
    }

    /**
     * 没有 recoverer 时，3 次失败后消息被 ack 丢掉，队列深度为 0，账本没有死信。
     */
    @Test
    @Order(16)
    void retryDrop_shouldAckAndDisappear() throws Exception {
        mockMvc.perform(json("/retry/drop", "{\"body\":\"gone\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.detail.attempts").value(3))
                .andExpect(jsonPath("$.data.detail.queueDepth").value(0))
                .andExpect(jsonPath("$.data.consumed.length()").value(0));
    }

    /**
     * 交换机不存在：不能被当成发布成功。放在最后，channel 被关闭也不影响前面的用例。
     */
    @Test
    @Order(100)
    void confirmMissingExchange_shouldNotAck() throws Exception {
        mockMvc.perform(json("/confirm/missing-exchange", "{\"body\":\"no-exchange\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matched").value(true))
                .andExpect(jsonPath("$.data.detail.confirm.ack").value(false))
                .andExpect(jsonPath("$.data.consumed.length()").value(0));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder json(String path, String body) {
        return post("/api/rabbitmq-advanced" + path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private static void assertElapsedAtLeast(MvcResult result, String path, long min) throws Exception {
        Number elapsed = JsonPath.read(result.getResponse().getContentAsString(), path);
        assertTrue(elapsed != null && elapsed.longValue() >= min, path + "=" + elapsed + "，应至少 " + min);
    }
}
