package com.xiesn.springboot.mq.rocketmq.advanced;

import com.xiesn.springboot.mq.rocketmq.advanced.config.AdvancedTopics;
import com.xiesn.springboot.mq.rocketmq.advanced.service.AdvancedCaseService;
import com.xiesn.springboot.mq.rocketmq.advanced.support.Attempt;
import com.xiesn.springboot.mq.rocketmq.advanced.support.RocketMqBrokers;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 对着真实 Broker 跑重试、死信、轨迹和内存幂等。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RocketmqAdvancedIntegrationTest {

    static {
        RocketMqBrokers.ensureStarted();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AdvancedCaseService caseService;

    /**
     * 等轨迹监听器真正消费到一条消息，再跑重试和死信。订阅没完成时发出去的失败消息可能直接被跳过。
     */
    @BeforeAll
    void waitUntilConsumersAttached() {
        long deadline = System.currentTimeMillis() + 40000;
        while (System.currentTimeMillis() < deadline) {
            String token = "warm" + System.nanoTime();
            caseService.sendForTrace(token);
            try {
                Thread.sleep(400);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(ex);
            }
            if (!caseService.attempts(AdvancedTopics.CASE_TRACE, token).isEmpty()) {
                return;
            }
        }
        throw new IllegalStateException("40 秒内轨迹案例没有被消费，消费者没有连上 Broker");
    }

    @Test
    void overview_shouldExposePort() throws Exception {
        mockMvc.perform(get("/api/rocketmq-advanced/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.port").value(8125));
    }

    @Test
    void concurrentRetry_shouldNotBlockTheNextMessage() {
        String token = token();
        caseService.sendConcurrentRetry(token);
        await(() -> success(AdvancedTopics.CASE_RETRY_CONCURRENT, token, "|A|") != null
                && success(AdvancedTopics.CASE_RETRY_CONCURRENT, token, "|B|") != null, Duration.ofSeconds(20));
        Attempt failed = failedOnce(AdvancedTopics.CASE_RETRY_CONCURRENT, token, "|A|");
        Attempt a = success(AdvancedTopics.CASE_RETRY_CONCURRENT, token, "|A|");
        Attempt b = success(AdvancedTopics.CASE_RETRY_CONCURRENT, token, "|B|");
        assertTrue(failed.reconsumeTimes() < a.reconsumeTimes(), "A 的成功投递应比失败那次重试次数更大");
        assertTrue(b.receivedAt() < a.receivedAt(),
                "并发模式下 B 不应等 A 重试成功。B=" + b.receivedAt() + " A=" + a.receivedAt());
    }

    @Test
    void orderlyRetry_shouldHoldTheQueue() {
        String token = token();
        caseService.sendOrderlyRetry(token);
        await(() -> success(AdvancedTopics.CASE_RETRY_ORDERLY, token, "|A|") != null
                && success(AdvancedTopics.CASE_RETRY_ORDERLY, token, "|B|") != null, Duration.ofSeconds(20));
        Attempt a = success(AdvancedTopics.CASE_RETRY_ORDERLY, token, "|A|");
        Attempt b = success(AdvancedTopics.CASE_RETRY_ORDERLY, token, "|B|");
        assertTrue(failedOnce(AdvancedTopics.CASE_RETRY_ORDERLY, token, "|A|").failed());
        assertTrue(b.receivedAt() >= a.receivedAt(),
                "顺序模式下 B 必须在 A 成功之后。A=" + a.receivedAt() + " B=" + b.receivedAt());
    }

    @Test
    void deadLetter_shouldBeVisibleAndReplayable() {
        String token = token();
        caseService.sendToDeadLetter(token);
        await(() -> caseService.attempts(AdvancedTopics.CASE_DLQ, token).size() >= 3, Duration.ofSeconds(40));
        List<Map<String, Object>> dead = caseService.inspectDeadLetter(15000);
        assertTrue(dead.stream().anyMatch(row -> String.valueOf(row.get("body")).contains(token)),
                "死信里没有 " + token + " ，实际 " + dead);
        caseService.replay(token);
        await(() -> !caseService.attempts(AdvancedTopics.CASE_REPLAY, token).isEmpty(), Duration.ofSeconds(15));
        assertFalse(caseService.attempts(AdvancedTopics.CASE_REPLAY, token).get(0).failed());
    }

    @Test
    void trace_shouldRecordPublishAndConsume() {
        String token = token();
        Map<String, Object> sent = caseService.sendForTrace(token);
        await(() -> !caseService.attempts(AdvancedTopics.CASE_TRACE, token).isEmpty(), Duration.ofSeconds(15));
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) sent.get("sendResult");
        String msgId = String.valueOf(result.get("msgId"));
        String offsetMsgId = String.valueOf(sent.get("offsetMsgId"));
        List<Map<String, Object>> traces = caseService.queryTrace(msgId, offsetMsgId);
        assertTrue(traces.stream().anyMatch(row -> "Pub".equals(row.get("traceType"))), "缺少 Pub 轨迹: " + traces);
        assertTrue(traces.stream().anyMatch(row -> "SubAfter".equals(row.get("traceType"))), "缺少 SubAfter 轨迹: " + traces);
    }

    @Test
    void idempotent_shouldApplyOnceInMemory() {
        String token = token();
        caseService.sendDuplicate(token);
        await(() -> caseService.idempotentStore().seen(token) >= 2, Duration.ofSeconds(15));
        assertEquals(2, caseService.idempotentStore().seen(token));
        assertTrue(caseService.idempotentStore().executed(token));
        assertEquals(2, caseService.attempts(AdvancedTopics.CASE_IDEMPOTENT, token).size());
    }

    private Attempt success(String caseId, String token, String marker) {
        return caseService.attempts(caseId, token).stream()
                .filter(item -> !item.failed() && item.body().contains(marker))
                .findFirst()
                .orElse(null);
    }

    private Attempt failedOnce(String caseId, String token, String marker) {
        return caseService.attempts(caseId, token).stream()
                .filter(item -> item.failed() && item.body().contains(marker))
                .findFirst()
                .orElseThrow();
    }

    private static String token() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static void await(BooleanSupplier condition, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(ex);
            }
        }
        assertTrue(condition.getAsBoolean(), "等待超时 " + timeout);
    }
}
