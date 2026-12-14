package com.xiesn.springboot.mq.kafka.advanced;

import com.xiesn.springboot.mq.kafka.advanced.scenario.ConsumerIdempotenceScenario;
import com.xiesn.springboot.mq.kafka.advanced.scenario.EosScenario;
import com.xiesn.springboot.mq.kafka.advanced.scenario.IdempotenceScenario;
import com.xiesn.springboot.mq.kafka.advanced.scenario.OrderingScenario;
import com.xiesn.springboot.mq.kafka.advanced.scenario.TransactionScenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 连真实 KRaft broker 跑 #122。broker 由 spring-kafka-test 按客户端同版本拉起。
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
class KafkaAdvancedIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private IdempotenceScenario idempotenceScenario;

    @Autowired
    private OrderingScenario orderingScenario;

    @Autowired
    private TransactionScenario transactionScenario;

    @Autowired
    private EosScenario eosScenario;

    @Autowired
    private ConsumerIdempotenceScenario consumerIdempotenceScenario;

    /**
     * 总览能连上测试 broker。
     */
    @Test
    void overview_shouldReachBroker() throws Exception {
        mockMvc.perform(get("/api/kafka-advanced/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.port").value(8122))
                .andExpect(jsonPath("$.data.broker.reachable").value(true));
    }

    /**
     * 幂等生产者不去掉两次业务发送。
     */
    @Test
    void idempotence_shouldKeepTwoBusinessSends() {
        IdempotenceScenario.DuplicateSendResult result = idempotenceScenario.twoSendsAreNotDeduplicated();
        assertTrue(result.keptBothSends(), result.toString());
        assertFalse(result.retryDedupShown(), result.toString());
        assertEquals(List.of("pay-1", "pay-1"), result.readBack(), result.toString());
    }

    /**
     * acks=1 或 in-flight&gt;5 在显式幂等下不能创建生产者。
     */
    @Test
    void idempotence_shouldRejectConflictingConfig() {
        IdempotenceScenario.ConfigGuardResult result = idempotenceScenario.configGuard();
        assertTrue(result.guardsHold(), result.toString());
    }

    /**
     * 同一 key 在一个分区内保持发送顺序。
     */
    @Test
    void order_sameKeyShouldStayOrdered() {
        OrderingScenario.SameKeyOrderResult result = orderingScenario.sameKey();
        assertTrue(result.singlePartition(), result.toString());
        assertTrue(result.inSendOrder(), result.toString());
    }

    /**
     * 两个分区各自有序，合起来不是全局顺序。
     */
    @Test
    void order_crossPartitionShouldKeepPerPartitionOrder() {
        OrderingScenario.CrossPartitionResult result = orderingScenario.crossPartition();
        assertTrue(result.perPartitionOk(), result.toString());
        assertEquals(List.of("A1", "B1", "A2", "B2"), result.sendOrder());
    }

    /**
     * 乱序条件能被配置出来，但没有注入真实的乱序样本。
     */
    @Test
    void order_inflightConditionShouldMatchDocs() {
        OrderingScenario.InflightConditionResult result = orderingScenario.retryInflightCondition();
        assertTrue(result.matchesDoc(), result.toString());
        assertFalse(result.actualReorderInjected(), result.toString());
    }

    /**
     * read_committed / read_uncommitted 对提交、中止、未完成事务的差别。
     */
    @Test
    void transaction_visibilityShouldFollowIsolationLevel() {
        TransactionScenario.VisibilityResult result = transactionScenario.visibility();
        assertTrue(result.matchesDoc(), result.toString());
    }

    /**
     * Spring 模板：回调抛异常则 abort，read_committed 看不到那条。
     */
    @Test
    void transaction_springTemplateShouldAbortOnException() {
        TransactionScenario.SpringTemplateResult result = transactionScenario.springTemplate();
        assertTrue(result.matchesDoc(), result.toString());
        assertFalse(result.committedView().contains("spring-aborted"), result.toString());
    }

    /**
     * EOS 提交后，输出可见且输入 offset 不再重放。
     */
    @Test
    void eos_commitShouldPublishAndAdvanceOffset() {
        EosScenario.EosResult result = eosScenario.commitPath();
        assertTrue(result.atomic(), result.toString());
        assertEquals(List.of("out-in-1", "out-in-2"), result.outputCommitted(), result.toString());
        assertTrue(result.restartedInput().isEmpty(), result.toString());
    }

    /**
     * EOS 中止后，read_committed 看不到输出，新消费者重读输入。
     */
    @Test
    void eos_abortShouldHideOutputAndReplayInput() {
        EosScenario.EosResult result = eosScenario.abortPath();
        assertTrue(result.atomic(), result.toString());
        assertTrue(result.outputCommitted().isEmpty(), result.toString());
        assertEquals(List.of("in-1", "in-2"), result.restartedInput(), result.toString());
        assertTrue(result.sameConsumerAgain().isEmpty(), result.toString());
    }

    /**
     * 内存幂等：同进程第二次跳过，新仓库模拟重启后再次执行。
     */
    @Test
    void consumerIdempotence_shouldForgetAfterRestart() {
        ConsumerIdempotenceScenario.MemoryIdempotenceResult result = consumerIdempotenceScenario.replayThenRestart();
        assertTrue(result.memoryOnly(), result.toString());
        assertEquals(1, result.firstEffect());
        assertEquals(0, result.secondEffect());
        assertEquals(1, result.afterRestart());
    }
}
