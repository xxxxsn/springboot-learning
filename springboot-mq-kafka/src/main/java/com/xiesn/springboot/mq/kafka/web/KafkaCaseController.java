package com.xiesn.springboot.mq.kafka.web;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.mq.kafka.scenario.ConsumerGroupScenario;
import com.xiesn.springboot.mq.kafka.scenario.OffsetScenario;
import com.xiesn.springboot.mq.kafka.scenario.PartitionScenario;
import com.xiesn.springboot.mq.kafka.scenario.SeekScenario;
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
 * #121 的 HTTP 入口。每个 POST 会真的连 broker 跑完一个案例，结果放在 {@code R.data}。
 * <p>broker 没起来时，案例接口返回业务错误码和原因；overview 里的 reachable 用来先确认连通。</p>
 */
@RestController
@RequestMapping("/api/kafka")
public class KafkaCaseController {

    private static final Logger log = LoggerFactory.getLogger(KafkaCaseController.class);

    private final String bootstrapServers;
    private final PartitionScenario partitionScenario;
    private final ConsumerGroupScenario consumerGroupScenario;
    private final OffsetScenario offsetScenario;
    private final SeekScenario seekScenario;

    /**
     * @param bootstrapServers      broker 地址
     * @param partitionScenario     分区案例
     * @param consumerGroupScenario 消费组案例
     * @param offsetScenario        offset 案例
     * @param seekScenario          seek 案例
     */
    public KafkaCaseController(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers,
                               PartitionScenario partitionScenario,
                               ConsumerGroupScenario consumerGroupScenario,
                               OffsetScenario offsetScenario,
                               SeekScenario seekScenario) {
        this.bootstrapServers = bootstrapServers;
        this.partitionScenario = partitionScenario;
        this.consumerGroupScenario = consumerGroupScenario;
        this.offsetScenario = offsetScenario;
        this.seekScenario = seekScenario;
    }

    /**
     * 案例清单和 broker 是否可达。探测失败不影响进程启动。
     *
     * @return 模块说明
     */
    @GetMapping("/overview")
    public R<Map<String, Object>> overview() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("module", "springboot-mq-kafka");
        data.put("number", 121);
        data.put("port", 8121);
        data.put("bootstrapServers", bootstrapServers);
        data.put("broker", probe());
        data.put("cases", List.of(
                "POST /api/kafka/partitions/same-key",
                "POST /api/kafka/partitions/no-key",
                "POST /api/kafka/groups/share",
                "POST /api/kafka/groups/broadcast",
                "POST /api/kafka/groups/idle",
                "POST /api/kafka/groups/rebalance",
                "POST /api/kafka/offsets/redeliver",
                "POST /api/kafka/offsets/partial-commit",
                "POST /api/kafka/offsets/commit-skip",
                "POST /api/kafka/offsets/auto-commit",
                "POST /api/kafka/offsets/commit-failed",
                "POST /api/kafka/offsets/seek"
        ));
        data.put("observe", "看响应里的 whatItShows / pitfall，以及分区、offset、分配列表。日志关键字同 topic 名。");
        return R.ok(data);
    }

    /**
     * @return 相同 key 的分区结果
     */
    @PostMapping("/partitions/same-key")
    public R<PartitionScenario.SameKeyResult> sameKey() {
        return run(partitionScenario::sameKey);
    }

    /**
     * @return 无 key 的粘滞分区结果
     */
    @PostMapping("/partitions/no-key")
    public R<PartitionScenario.NoKeyResult> noKey() {
        return run(partitionScenario::noKey);
    }

    /**
     * @return 同组分摊
     */
    @PostMapping("/groups/share")
    public R<ConsumerGroupScenario.ShareResult> share() {
        return run(consumerGroupScenario::share);
    }

    /**
     * @return 不同组各收全量
     */
    @PostMapping("/groups/broadcast")
    public R<ConsumerGroupScenario.BroadcastResult> broadcast() {
        return run(consumerGroupScenario::broadcast);
    }

    /**
     * @return 多出来的消费者空闲
     */
    @PostMapping("/groups/idle")
    public R<ConsumerGroupScenario.IdleResult> idle() {
        return run(consumerGroupScenario::idle);
    }

    /**
     * @return rebalance 前后的分配
     */
    @PostMapping("/groups/rebalance")
    public R<ConsumerGroupScenario.RebalanceResult> rebalance() {
        return run(consumerGroupScenario::rebalance);
    }

    /**
     * @return 未提交则重读
     */
    @PostMapping("/offsets/redeliver")
    public R<OffsetScenario.RedeliveryResult> redeliver() {
        return run(offsetScenario::processingFailureRedelivers);
    }

    /**
     * @return 从已提交 offset 接着读
     */
    @PostMapping("/offsets/partial-commit")
    public R<OffsetScenario.PartialCommitResult> partialCommit() {
        return run(offsetScenario::resumeFromCommittedOffset);
    }

    /**
     * @return 提交之后跳过旧消息
     */
    @PostMapping("/offsets/commit-skip")
    public R<OffsetScenario.SkipResult> commitSkip() {
        return run(offsetScenario::commitSkipsProcessed);
    }

    /**
     * @return 自动提交超前于业务处理
     */
    @PostMapping("/offsets/auto-commit")
    public R<OffsetScenario.AutoCommitResult> autoCommit() {
        return run(offsetScenario::autoCommitRunsAheadOfProcessing);
    }

    /**
     * @return poll 超时后的提交失败
     */
    @PostMapping("/offsets/commit-failed")
    public R<OffsetScenario.CommitFailedResult> commitFailed() {
        return run(offsetScenario::commitFailsAfterPollTimeout);
    }

    /**
     * @return seek 与重放
     */
    @PostMapping("/offsets/seek")
    public R<SeekScenario.SeekResult> seek() {
        return run(seekScenario::replay);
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
            log.error("Kafka 案例执行失败", ex);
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
