package com.xiesn.springboot.mq.kafka;

import com.xiesn.springboot.mq.kafka.scenario.ConsumerGroupScenario;
import com.xiesn.springboot.mq.kafka.scenario.OffsetScenario;
import com.xiesn.springboot.mq.kafka.scenario.PartitionScenario;
import com.xiesn.springboot.mq.kafka.scenario.SeekScenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.web.servlet.MockMvc;

import java.util.HashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 连真实 broker 跑 #121 的案例。
 * <p>
 * {@code @EmbeddedKafka(kraft = true)} 启动的是 Spring Kafka 测试包里的 KRaft broker，
 * 版本跟 Boot 3.5.16 管理的 kafka-clients 3.9.2 一致。单节点上事务日志副本因子在注解里设为 1。
 * </p>
 */
@SpringBootTest(properties = "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}")
@EmbeddedKafka(kraft = true, partitions = 1, brokerProperties = {
        "transaction.state.log.replication.factor=1",
        "transaction.state.log.min.isr=1",
        "offsets.topic.replication.factor=1",
        "default.replication.factor=1",
        "min.insync.replicas=1",
        "group.initial.rebalance.delay.ms=0"
})
@AutoConfigureMockMvc
@Timeout(value = 180, unit = TimeUnit.SECONDS)
class KafkaLearningIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PartitionScenario partitionScenario;

    @Autowired
    private ConsumerGroupScenario consumerGroupScenario;

    @Autowired
    private OffsetScenario offsetScenario;

    @Autowired
    private SeekScenario seekScenario;

    /**
     * 总览能连上测试 broker。
     */
    @Test
    void overview_shouldReachBroker() throws Exception {
        mockMvc.perform(get("/api/kafka/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.port").value(8121))
                .andExpect(jsonPath("$.data.broker.reachable").value(true));
    }

    /**
     * HTTP 入口会真的跑相同 key 案例。
     */
    @Test
    void sameKey_http_shouldStayOnOnePartition() throws Exception {
        mockMvc.perform(post("/api/kafka/partitions/same-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.samePartition").value(true))
                .andExpect(jsonPath("$.data.explicitPartitionOverridesKey").value(true))
                .andExpect(jsonPath("$.data.distinctPartitionsForDifferentKeys").value(org.hamcrest.Matchers.greaterThan(1)));
    }

    /**
     * 无 key：大 batch 粘住，小 batch 会换分区。
     */
    @Test
    void noKey_shouldStickThenSwitch() {
        PartitionScenario.NoKeyResult result = partitionScenario.noKey();
        assertTrue(result.stickyHeldOnePartition(), result.toString());
        assertTrue(result.switchedAfterBatchFull(), result.toString());
    }

    /**
     * 同组两个消费者分区不交叉，消息并集是全部 4 条。
     */
    @Test
    void share_shouldSplitPartitions() {
        ConsumerGroupScenario.ShareResult result = consumerGroupScenario.share();
        assertTrue(result.assignmentsDisjoint(), result.toString());
        assertEquals(1, result.firstPartitions().size(), result.toString());
        assertEquals(1, result.secondPartitions().size(), result.toString());
        assertEquals(4, result.firstValues().size() + result.secondValues().size(), result.toString());
        assertEquals(4, new HashSet<>(concat(result.firstValues(), result.secondValues())).size(), result.toString());
    }

    /**
     * 不同组各自读到 m1 m2 m3。
     */
    @Test
    void broadcast_shouldDeliverFullLogToEachGroup() {
        ConsumerGroupScenario.BroadcastResult result = consumerGroupScenario.broadcast();
        assertTrue(result.bothFull(), result.toString());
        assertNotEquals(result.groupA(), result.groupB());
    }

    /**
     * 3 个消费者、2 个分区，恰好一个空闲。
     */
    @Test
    void idle_shouldLeaveOneConsumerUnassigned() {
        ConsumerGroupScenario.IdleResult result = consumerGroupScenario.idle();
        assertTrue(result.exactlyOneIdle(), result.toString());
    }

    /**
     * 第二个成员加入后，原来独占的 3 个分区被拆开。
     */
    @Test
    void rebalance_shouldMovePartitions() {
        ConsumerGroupScenario.RebalanceResult result = consumerGroupScenario.rebalance();
        assertTrue(result.observed(), result.toString());
        assertEquals(List.of(0, 1, 2), result.before(), result.toString());
        assertTrue(result.disjoint(), result.toString());
        assertTrue(result.coversAll(), result.toString());
        assertFalse(result.afterSecond().isEmpty(), result.toString());
    }

    /**
     * 不提交就关闭，同一组会把三条再读出来。
     */
    @Test
    void redeliver_shouldReplayWhenCommitSkipped() {
        OffsetScenario.RedeliveryResult result = offsetScenario.processingFailureRedelivers();
        assertTrue(result.replayed(), result.toString());
    }

    /**
     * 只提交第一条之后的位置，重读从 m1 开始。
     */
    @Test
    void partialCommit_shouldResumeFromCommittedOffset() {
        OffsetScenario.PartialCommitResult result = offsetScenario.resumeFromCommittedOffset();
        assertTrue(result.resumedFromNext(), result.toString());
        assertEquals(1L, result.committedOffset(), result.toString());
    }

    /**
     * 全部提交后旧消息不再出现，新消息可以读到。
     */
    @Test
    void commitSkip_shouldHideCommittedRecords() {
        OffsetScenario.SkipResult result = offsetScenario.commitSkipsProcessed();
        assertTrue(result.skipped(), result.toString());
    }

    /**
     * 自动提交在业务失败时仍然把 position 提交掉。
     */
    @Test
    void autoCommit_shouldSkipFailedProcessing() {
        OffsetScenario.AutoCommitResult result = offsetScenario.autoCommitRunsAheadOfProcessing();
        assertTrue(result.processingMarkedFailed(), result.toString());
        assertTrue(result.lostBecauseCommitRanAhead(), result.toString());
    }

    /**
     * poll 间隔超限后提交被拒绝，另一个成员重读未提交的消息。
     */
    @Test
    void commitFailed_shouldReplayFromLastCommit() {
        OffsetScenario.CommitFailedResult result = offsetScenario.commitFailsAfterPollTimeout();
        assertTrue(result.observed(), result.toString());
        assertEquals("CommitFailedException", result.failureType(), result.toString());
        assertEquals(List.of("c0", "c1"), result.replayed(), result.toString());
    }

    /**
     * 未分配不能 seek；seek(2) 跳过前两条；seekToBeginning 重放 5 条。
     */
    @Test
    void seek_shouldReplayFromOffsetAndBeginning() {
        SeekScenario.SeekResult result = seekScenario.replay();
        assertTrue(result.observed(), result.toString());
    }

    private static List<String> concat(List<String> left, List<String> right) {
        List<String> all = new java.util.ArrayList<>(left);
        all.addAll(right);
        return all;
    }
}
