package com.xiesn.springboot.mq.rocketmq;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.lab.ConsumeModelLab;
import com.xiesn.springboot.mq.rocketmq.producer.RocketmqCaseService;
import com.xiesn.springboot.mq.rocketmq.support.Delivery;
import com.xiesn.springboot.mq.rocketmq.support.RocketMqBrokers;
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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 对着真实 Broker 跑 #124 的案例。静态块先于 Spring 上下文，避免消费者在 NameServer 出现前启动失败。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RocketmqCasesIntegrationTest {

    static {
        RocketMqBrokers.ensureStarted();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RocketmqCaseService caseService;

    @Autowired
    private ConsumeModelLab consumeModelLab;

    /**
     * 多个监听器各自一个客户端，第一次心跳可能要十几秒。
     * 用同步消息探活，避免后面的延迟、SQL、事务案例在订阅完成前就超时。
     */
    @BeforeAll
    void waitUntilConsumersAttached() {
        long deadline = System.currentTimeMillis() + 40000;
        while (System.currentTimeMillis() < deadline) {
            String token = "warm" + System.nanoTime();
            caseService.sendSync(token);
            sleep(400);
            if (!caseService.inbox(RocketmqTopics.CASE_SYNC, token).isEmpty()) {
                return;
            }
        }
        throw new IllegalStateException("40 秒内同步消息没有被消费，消费者没有连上 Broker");
    }

    @Test
    void overview_shouldListCases() throws Exception {
        mockMvc.perform(get("/api/rocketmq/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.port").value(8124))
                .andExpect(jsonPath("$.data.cases[0]").value("sync"));
    }

    @Test
    void syncAsyncAndOneWay_shouldBeConsumed() throws Exception {
        String token = token();
        mockMvc.perform(post("/api/rocketmq/send/sync").param("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.sendResult.sendStatus").value("SEND_OK"));
        caseService.sendAsync(token + "a");
        caseService.sendOneWay(token + "o");

        await(() -> !caseService.inbox(RocketmqTopics.CASE_SYNC, token).isEmpty(), Duration.ofSeconds(15));
        await(() -> !caseService.inbox(RocketmqTopics.CASE_ASYNC, token + "a").isEmpty(), Duration.ofSeconds(15));
        await(() -> !caseService.inbox(RocketmqTopics.CASE_ONEWAY, token + "o").isEmpty(), Duration.ofSeconds(15));
    }

    @Test
    void tagFilter_shouldSplitByExpression() {
        String token = token();
        caseService.sendTags(token);
        await(() -> caseService.inbox(RocketmqTopics.CASE_TAG_ALL, token).size() >= 3, Duration.ofSeconds(15));
        List<Delivery> paid = caseService.inbox(RocketmqTopics.CASE_TAG_PAID, token);
        List<Delivery> cancel = caseService.inbox(RocketmqTopics.CASE_TAG_CANCEL, token);
        assertEquals(1, paid.size(), "PAID 组应收且只收 PAID，实际 " + paid);
        assertTrue(paid.get(0).body().endsWith("|PAID"));
        assertEquals("PAID", paid.get(0).tags());
        assertEquals(1, cancel.size(), "CANCEL 组实际 " + cancel);
        assertTrue(cancel.get(0).body().endsWith("|CANCEL"));
        assertTrue(caseService.inbox(RocketmqTopics.CASE_TAG_ALL, token).stream()
                .anyMatch(item -> item.body().endsWith("|OTHER")));
    }

    @Test
    void sql92Filter_shouldSplitByAmount() {
        String token = token();
        caseService.sendSql(token);
        await(() -> !caseService.inbox(RocketmqTopics.CASE_SQL_HIGH, token).isEmpty()
                && !caseService.inbox(RocketmqTopics.CASE_SQL_LOW, token).isEmpty(), Duration.ofSeconds(15));
        List<Delivery> high = caseService.inbox(RocketmqTopics.CASE_SQL_HIGH, token);
        List<Delivery> low = caseService.inbox(RocketmqTopics.CASE_SQL_LOW, token);
        assertEquals(1, high.size(), "高金额组实际 " + high);
        assertTrue(high.get(0).body().endsWith("|180"));
        assertEquals(1, low.size(), "低金额组实际 " + low);
        assertTrue(low.get(0).body().endsWith("|50"));
    }

    @Test
    void orderlyShouldKeepSequenceWhileConcurrentCanPass() {
        String token = token();
        Map<String, Object> sent = caseService.sendOrderProbe(token);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> orderlySends = (List<Map<String, Object>>) sent.get("orderly");
        int queueId = ((Number) orderlySends.get(0).get("queueId")).intValue();
        assertTrue(orderlySends.stream().allMatch(item -> ((Number) item.get("queueId")).intValue() == queueId),
                "同一 hashKey 应进同一队列: " + orderlySends);

        await(() -> caseService.inbox(RocketmqTopics.CASE_ORDERLY, token).size() >= 3
                && caseService.inbox(RocketmqTopics.CASE_CONCURRENT, token).size() >= 3, Duration.ofSeconds(15));
        assertEquals("123", seqOf(caseService.inbox(RocketmqTopics.CASE_ORDERLY, token)));
        assertNotEquals("123", seqOf(caseService.inbox(RocketmqTopics.CASE_CONCURRENT, token)),
                "并发完成顺序不应仍是 1、2、3，实际 " + caseService.inbox(RocketmqTopics.CASE_CONCURRENT, token));
    }

    @Test
    void delayLevelAndArbitrarySeconds_shouldArriveLate() {
        String levelToken = token();
        String secondsToken = token();
        Map<String, Object> level = caseService.sendDelayLevel(levelToken);
        Map<String, Object> seconds = caseService.sendDelaySeconds(secondsToken);
        long levelSentAt = ((Number) level.get("sentAt")).longValue();
        long secondsSentAt = ((Number) seconds.get("sentAt")).longValue();

        sleep(300);
        assertTrue(caseService.inbox(RocketmqTopics.CASE_DELAY_LEVEL, levelToken).isEmpty(), "延迟级别 1 秒内不应投递");
        assertTrue(caseService.inbox(RocketmqTopics.CASE_DELAY_SECONDS, secondsToken).isEmpty(), "任意延迟 2 秒内不应投递");

        await(() -> !caseService.inbox(RocketmqTopics.CASE_DELAY_LEVEL, levelToken).isEmpty(), Duration.ofSeconds(20));
        // 5.3 的时间轮在客户端很多、订阅还在对齐时，2 秒的定时消息可能几十秒后才投递。
        await(() -> !caseService.inbox(RocketmqTopics.CASE_DELAY_SECONDS, secondsToken).isEmpty(), Duration.ofSeconds(60));
        long levelReceived = caseService.inbox(RocketmqTopics.CASE_DELAY_LEVEL, levelToken).get(0).receivedAt();
        long secondsReceived = caseService.inbox(RocketmqTopics.CASE_DELAY_SECONDS, secondsToken).get(0).receivedAt();
        assertTrue(levelReceived - levelSentAt >= 700, "延迟级别实际间隔 " + (levelReceived - levelSentAt));
        assertTrue(secondsReceived - secondsSentAt >= 1500, "任意延迟实际间隔 " + (secondsReceived - secondsSentAt));
    }

    @Test
    void batch_shouldBeConsumedOneByOne() {
        String token = token();
        caseService.sendBatch(token);
        await(() -> caseService.inbox(RocketmqTopics.CASE_BATCH, token).size() >= 3, Duration.ofSeconds(15));
        List<String> bodies = caseService.inbox(RocketmqTopics.CASE_BATCH, token).stream().map(Delivery::body).toList();
        assertTrue(bodies.contains(token + "|1") && bodies.contains(token + "|2") && bodies.contains(token + "|3"),
                "批量应拆成单条，实际 " + bodies);
    }

    @Test
    void broadcastShouldDuplicateAndClusterShouldNot() throws Exception {
        Map<String, Object> result = consumeModelLab.compare(token());
        @SuppressWarnings("unchecked")
        Map<String, Object> clustering = (Map<String, Object>) result.get("clustering");
        @SuppressWarnings("unchecked")
        Map<String, Object> broadcasting = (Map<String, Object>) result.get("broadcasting");
        assertEquals(8, ((Number) clustering.get("covered")).intValue(), "集群应覆盖全部消息: " + clustering);
        assertEquals(0, ((Number) clustering.get("overlap")).intValue(), "集群不应重复: " + clustering);
        assertEquals(8, ((Number) broadcasting.get("consumerA")).intValue(), "广播 A: " + broadcasting);
        assertEquals(8, ((Number) broadcasting.get("consumerB")).intValue(), "广播 B: " + broadcasting);
    }

    @Test
    void requestReply_shouldReturnPong() {
        String token = token();
        Map<String, Object> result = caseService.sendRpc(token);
        assertEquals("pong:" + token, result.get("reply"));
    }

    @Test
    void transaction_shouldHideRollbackAndDeliverCommitAfterCheck() {
        String commitToken = token();
        String rollbackToken = token();
        String unknownToken = token();
        caseService.sendTransaction(commitToken, "COMMIT");
        caseService.sendTransaction(rollbackToken, "ROLLBACK");
        Map<String, Object> unknown = caseService.sendTransaction(unknownToken, "UNKNOWN");
        assertEquals("UNKNOW", unknown.get("localState"));

        await(() -> !caseService.inbox(RocketmqTopics.CASE_TX, commitToken).isEmpty(), Duration.ofSeconds(20));
        await(() -> !caseService.inbox(RocketmqTopics.CASE_TX, unknownToken).isEmpty(), Duration.ofSeconds(20));
        sleep(2000);
        assertTrue(caseService.inbox(RocketmqTopics.CASE_TX, rollbackToken).isEmpty(),
                "ROLLBACK 不应被消费: " + caseService.inbox(RocketmqTopics.CASE_TX, rollbackToken));
        assertFalse(caseService.inbox(RocketmqTopics.CASE_TX, commitToken).isEmpty());
    }

    private static String seqOf(List<Delivery> deliveries) {
        StringBuilder builder = new StringBuilder();
        for (Delivery delivery : deliveries) {
            String[] parts = delivery.body().split("\\|");
            builder.append(parts[1]);
        }
        return builder.toString();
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
            sleep(100);
        }
        assertTrue(condition.getAsBoolean(), "等待超时 " + timeout);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
