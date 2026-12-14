package com.xiesn.springboot.mq.kafka.advanced.scenario;

import com.xiesn.springboot.mq.kafka.advanced.support.KafkaSupport;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.config.ConfigException;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 生产者幂等：只去掉「同一个生产者会话、同一个分区上，同一次发送的重试」。
 * <p>
 * Kafka 3.9 的 {@code enable.idempotence} 在没有冲突配置时默认是 true。
 * 打开之后 broker 按 PID + 分区序列号丢掉重复的重试请求。序列号是每次 {@code send()} 新的，
 * 所以业务上调用两次 {@code send()}，即使 key 和 value 完全一样，也会留下两条。
 * 换生产者、进程重启（新 PID）、写到另一个分区，都不在这个去重范围内。
 * </p>
 * <p>
 * 显式打开幂等时，{@code acks} 必须是 all，{@code retries} 必须大于 0，
 * {@code max.in.flight.requests.per.connection} 不能大于 5，否则构造生产者就抛 {@link ConfigException}。
 * 没有显式打开、但配了冲突项时，客户端会静默把幂等关掉，这是更隐蔽的一种错法。本案例把幂等写死成 true/false，避免走那条静默路径。
 * </p>
 */
@Service
public class IdempotenceScenario {

    private static final Logger log = LoggerFactory.getLogger(IdempotenceScenario.class);

    private final String bootstrapServers;

    /**
     * @param bootstrapServers {@code spring.kafka.bootstrap-servers}
     */
    public IdempotenceScenario(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        this.bootstrapServers = bootstrapServers;
    }

    /**
     * 幂等开着，连续两次 {@code send()} 同一份业务内容，日志里仍然是两条。
     *
     * @return 读回的条数
     */
    public DuplicateSendResult twoSendsAreNotDeduplicated() {
        String topic = KafkaSupport.newTopicName("idem-dup");
        KafkaSupport.createTopic(bootstrapServers, topic, 1);
        Map<String, Object> props = baseProducer();
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 5);
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
            KafkaSupport.send(producer, topic, 0, "pay-1", "pay-1");
            KafkaSupport.send(producer, topic, 0, "pay-1", "pay-1");
        }
        List<String> read = readEarliest(topic, 2);
        DuplicateSendResult result = new DuplicateSendResult(
                topic,
                true,
                read,
                read.size() == 2,
                false,
                "两次 send() 各有一个序列号，幂等生产者不会把它们收成一条。它防的是同一次 send 在丢应答之后的重试。",
                "跨分区、跨进程的业务去重要自己做（见消费端内存幂等案例）。这里没有模拟丢应答，所以也没有展示重试被 broker 丢掉的那一下。"
        );
        log.info("幂等不是业务去重 topic={} read={}", topic, read);
        return result;
    }

    /**
     * 四组配置：冲突配置拒绝启动，关掉幂等后不安全的 in-flight 可以启动。
     *
     * @return 每组配置是否创建成功
     */
    public ConfigGuardResult configGuard() {
        List<ConfigProbe> probes = List.of(
                probe("idempotence-on-acks-1", Map.of(
                        ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true,
                        ProducerConfig.ACKS_CONFIG, "1")),
                probe("idempotence-on-inflight-6", Map.of(
                        ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true,
                        ProducerConfig.ACKS_CONFIG, "all",
                        ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 6)),
                probe("idempotence-off-acks-1-inflight-6", Map.of(
                        ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, false,
                        ProducerConfig.ACKS_CONFIG, "1",
                        ProducerConfig.RETRIES_CONFIG, 3,
                        ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 6)),
                probe("idempotence-on-acks-all-inflight-5", Map.of(
                        ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true,
                        ProducerConfig.ACKS_CONFIG, "all",
                        ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 5))
        );
        boolean guardsHold = !probes.get(0).started()
                && "ConfigException".equals(probes.get(0).errorType())
                && !probes.get(1).started()
                && "ConfigException".equals(probes.get(1).errorType())
                && probes.get(2).started()
                && probes.get(3).started();
        ConfigGuardResult result = new ConfigGuardResult(
                probes,
                guardsHold,
                "显式开启幂等时，acks=1 或 max.in.flight>5 会在 new KafkaProducer 时失败；显式关闭后这些组合可以创建。",
                "如果只把 acks 改成 1、却不写 enable.idempotence=true，3.x 客户端会静默关闭幂等，而不是抛异常。对照实验必须把开关写死。"
        );
        log.info("幂等配置约束 hold={} probes={}", guardsHold, probes);
        return result;
    }

    private ConfigProbe probe(String name, Map<String, Object> overrides) {
        Map<String, Object> props = baseProducer();
        props.putAll(overrides);
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
            return new ConfigProbe(name, true, null, null);
        } catch (ConfigException ex) {
            return new ConfigProbe(name, false, ex.getClass().getSimpleName(), ex.getMessage());
        }
    }

    private Map<String, Object> baseProducer() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        return props;
    }

    private List<String> readEarliest(String topic, int expected) {
        try (KafkaConsumer<String, String> consumer =
                     KafkaSupport.openConsumer(bootstrapServers, KafkaSupport.newGroupId("idem"), Map.of())) {
            consumer.assign(List.of(new org.apache.kafka.common.TopicPartition(topic, 0)));
            return KafkaSupport.values(KafkaSupport.pollUntilCount(consumer, expected, Duration.ofSeconds(20)));
        }
    }

    /**
     * @param topic            topic
     * @param idempotenceEnabled 生产者是否打开幂等
     * @param readBack         读回的 value
     * @param keptBothSends    两次发送是否都在
     * @param retryDedupShown  是否演示了丢应答重试被去掉；本案例固定为 false
     * @param whatItShows      这个案例在演示什么
     * @param pitfall          容易错在哪里
     */
    public record DuplicateSendResult(String topic,
                                      boolean idempotenceEnabled,
                                      List<String> readBack,
                                      boolean keptBothSends,
                                      boolean retryDedupShown,
                                      String whatItShows,
                                      String pitfall) {
    }

    /**
     * @param name         配置名
     * @param started      生产者是否创建成功
     * @param errorType    失败时的异常类名
     * @param errorMessage 失败说明
     */
    public record ConfigProbe(String name, boolean started, String errorType, String errorMessage) {
    }

    /**
     * @param probes      四组探测
     * @param guardsHold  拒绝和放行是否符合文档
     * @param whatItShows 这个案例在演示什么
     * @param pitfall     容易错在哪里
     */
    public record ConfigGuardResult(List<ConfigProbe> probes,
                                    boolean guardsHold,
                                    String whatItShows,
                                    String pitfall) {
    }
}
