package com.xiesn.springboot.mq.kafka.advanced.web;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.mq.kafka.advanced.scenario.ConsumerIdempotenceScenario;
import com.xiesn.springboot.mq.kafka.advanced.scenario.EosScenario;
import com.xiesn.springboot.mq.kafka.advanced.scenario.IdempotenceScenario;
import com.xiesn.springboot.mq.kafka.advanced.scenario.OrderingScenario;
import com.xiesn.springboot.mq.kafka.advanced.scenario.TransactionScenario;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * #122 的 HTTP 入口。POST 会连 broker 跑完对应案例。
 */
@RestController
@RequestMapping("/api/kafka-advanced")
public class KafkaAdvancedController {

    private static final Logger log = LoggerFactory.getLogger(KafkaAdvancedController.class);

    private final String bootstrapServers;
    private final IdempotenceScenario idempotenceScenario;
    private final OrderingScenario orderingScenario;
    private final TransactionScenario transactionScenario;
    private final EosScenario eosScenario;
    private final ConsumerIdempotenceScenario consumerIdempotenceScenario;

    /**
     * @param bootstrapServers             broker 地址
     * @param idempotenceScenario          生产者幂等
     * @param orderingScenario             顺序
     * @param transactionScenario          事务可见性
     * @param eosScenario                  消费-处理-生产
     * @param consumerIdempotenceScenario  消费端业务幂等
     */
    public KafkaAdvancedController(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers,
                                   IdempotenceScenario idempotenceScenario,
                                   OrderingScenario orderingScenario,
                                   TransactionScenario transactionScenario,
                                   EosScenario eosScenario,
                                   ConsumerIdempotenceScenario consumerIdempotenceScenario) {
        this.bootstrapServers = bootstrapServers;
        this.idempotenceScenario = idempotenceScenario;
        this.orderingScenario = orderingScenario;
        this.transactionScenario = transactionScenario;
        this.eosScenario = eosScenario;
        this.consumerIdempotenceScenario = consumerIdempotenceScenario;
    }

    /**
     * @return 案例清单和 broker 是否可达
     */
    @GetMapping("/overview")
    public R<Map<String, Object>> overview() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("module", "springboot-mq-kafka-advanced");
        data.put("number", 122);
        data.put("port", 8122);
        data.put("bootstrapServers", bootstrapServers);
        data.put("broker", probe());
        data.put("cases", List.of(
                "POST /api/kafka-advanced/idempotence/two-sends",
                "POST /api/kafka-advanced/idempotence/config-guard",
                "POST /api/kafka-advanced/order/same-key",
                "POST /api/kafka-advanced/order/inflight-condition",
                "POST /api/kafka-advanced/transactions/visibility",
                "POST /api/kafka-advanced/transactions/spring-template",
                "POST /api/kafka-advanced/eos/commit",
                "POST /api/kafka-advanced/eos/abort",
                "POST /api/kafka-advanced/idempotence/consumer-memory"
        ));
        data.put("notCovered", List.of(
                "网络丢应答导致的生产者重试去重：做不到稳定复现",
                "关闭幂等后 in-flight>1 的真实乱序样本：同样需要弄丢某一批的应答",
                "数据库和 Kafka 的跨资源事务：属于 #123，不在本模块"
        ));
        return R.ok(data);
    }

    /**
     * @return 两次 send 不会被幂等生产者收成一条
     */
    @PostMapping("/idempotence/two-sends")
    public R<IdempotenceScenario.DuplicateSendResult> twoSends() {
        return run(idempotenceScenario::twoSendsAreNotDeduplicated);
    }

    /**
     * @return 幂等配置约束
     */
    @PostMapping("/idempotence/config-guard")
    public R<IdempotenceScenario.ConfigGuardResult> configGuard() {
        return run(idempotenceScenario::configGuard);
    }

    /**
     * @return 同一 key 的分区内顺序
     */
    @PostMapping("/order/same-key")
    public R<OrderingScenario.SameKeyOrderResult> sameKey() {
        return run(orderingScenario::sameKey);
    }

    /**
     * @return 乱序窗口的配置条件
     */
    @PostMapping("/order/inflight-condition")
    public R<OrderingScenario.InflightConditionResult> inflight() {
        return run(orderingScenario::retryInflightCondition);
    }

    /**
     * @return 事务提交 / 中止的可见性
     */
    @PostMapping("/transactions/visibility")
    public R<TransactionScenario.VisibilityResult> visibility() {
        return run(transactionScenario::visibility);
    }

    /**
     * @return KafkaTemplate 本地事务
     */
    @PostMapping("/transactions/spring-template")
    public R<TransactionScenario.SpringTemplateResult> springTemplate() {
        return run(transactionScenario::springTemplate);
    }

    /**
     * @return EOS 提交
     */
    @PostMapping("/eos/commit")
    public R<EosScenario.EosResult> eosCommit() {
        return run(eosScenario::commitPath);
    }

    /**
     * @return EOS 中止
     */
    @PostMapping("/eos/abort")
    public R<EosScenario.EosResult> eosAbort() {
        return run(eosScenario::abortPath);
    }

    /**
     * @return 内存业务幂等
     */
    @PostMapping("/idempotence/consumer-memory")
    public R<ConsumerIdempotenceScenario.MemoryIdempotenceResult> consumerMemory() {
        return run(consumerIdempotenceScenario::replayThenRestart);
    }

    private Map<String, Object> probe() {
        Map<String, Object> config = Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 3000,
                AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 3000
        );
        try (AdminClient admin = AdminClient.create(config)) {
            String clusterId = admin.describeCluster().clusterId().get(3, TimeUnit.SECONDS);
            return Map.of("reachable", true, "clusterId", clusterId);
        } catch (Exception ex) {
            log.warn("Kafka 不可达 bootstrap={} reason={}", bootstrapServers, ex.toString());
            Map<String, Object> down = new LinkedHashMap<>();
            down.put("reachable", false);
            down.put("reason", ex.getMessage());
            return down;
        }
    }

    private <T> R<T> run(Supplier<T> action) {
        try {
            return R.ok(action.get());
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("Kafka 进阶案例执行失败", ex);
            throw new BusinessException(rootMessage(ex));
        }
    }

    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null ? current.getClass().getSimpleName() : message;
    }
}
