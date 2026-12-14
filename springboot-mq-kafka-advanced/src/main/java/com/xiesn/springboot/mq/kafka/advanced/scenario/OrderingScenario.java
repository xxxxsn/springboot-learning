package com.xiesn.springboot.mq.kafka.advanced.scenario;

import com.xiesn.springboot.mq.kafka.advanced.support.KafkaSupport;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.ConfigException;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 顺序只在单个分区内成立，而且和重试、未确认请求数绑在一起。
 * <p>
 * 同一 key 在不指定 partition 时进入同一分区，分区内 offset 递增就是发送顺序。
 * 不同分区之间没有全局顺序。{@code ConsumerRecords} 的迭代通常按分区排，不是按发送先后排。
 * </p>
 * <p>
 * Kafka 3.9 文档：{@code enable.idempotence=false} 且 {@code max.in.flight.requests.per.connection > 1}
 * 且 {@code retries > 0} 时，前一个批次失败重试、后一个批次先成功，同一分区里的记录会乱序。
 * 幂等打开且 in-flight ≤ 5 时，协议保证分区内顺序，不必把 in-flight 降到 1。
 * 本案例不注入「应答丢失」，所以不会造出一份被打乱的消息；能稳定看到的是这个配置窗口开不开得了。
 * </p>
 */
@Service
public class OrderingScenario {

    private static final Logger log = LoggerFactory.getLogger(OrderingScenario.class);

    private final String bootstrapServers;

    /**
     * @param bootstrapServers {@code spring.kafka.bootstrap-servers}
     */
    public OrderingScenario(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        this.bootstrapServers = bootstrapServers;
    }

    /**
     * 同一 key 的 10 条消息落在一个分区，且消费顺序与发送顺序一致。
     * <p>条件：不指定 partition，生产者幂等开着（默认），同步等待每条 ack。没有失败重试。</p>
     *
     * @return 分区和读回的顺序
     */
    public SameKeyOrderResult sameKey() {
        String topic = KafkaSupport.newTopicName("order-key");
        KafkaSupport.createTopic(bootstrapServers, topic, 3);
        List<String> sent = new ArrayList<>();
        List<Integer> partitions = new ArrayList<>();
        try (KafkaProducer<String, String> producer = KafkaSupport.openProducer(bootstrapServers, Map.of())) {
            for (int i = 0; i < 10; i++) {
                String value = String.format("n%02d", i);
                sent.add(value);
                partitions.add(KafkaSupport.send(producer, topic, null, "order-9", value).partition());
            }
        }
        int partition = partitions.get(0);
        List<String> read;
        try (KafkaConsumer<String, String> consumer =
                     KafkaSupport.openConsumer(bootstrapServers, KafkaSupport.newGroupId("order"), Map.of())) {
            consumer.assign(List.of(new TopicPartition(topic, partition)));
            read = KafkaSupport.values(KafkaSupport.pollUntilCount(consumer, sent.size(), Duration.ofSeconds(20)));
        }
        boolean onePartition = partitions.stream().distinct().count() == 1;
        SameKeyOrderResult result = new SameKeyOrderResult(
                topic,
                "order-9",
                partition,
                onePartition,
                sent,
                read,
                sent.equals(read),
                "同一 key 进同一分区。分区内 offset 递增，消费顺序就是发送顺序。",
                "这个顺序过不了分区边界。重试把后写的批次先落盘时，只有关掉幂等且 in-flight>1 才会在同一分区里打乱，见 inflight 案例。"
        );
        log.info("同 key 顺序 topic={} partition={} ordered={}", topic, partition, result.inSendOrder());
        return result;
    }

    /**
     * 显式写到两个分区。每个分区内部保持发送顺序，拼起来的列表不是全局发送顺序。
     *
     * @return 各分区的 value
     */
    public CrossPartitionResult crossPartition() {
        String topic = KafkaSupport.newTopicName("order-cross");
        KafkaSupport.createTopic(bootstrapServers, topic, 2);
        List<String> sendOrder = List.of("A1", "B1", "A2", "B2");
        try (KafkaProducer<String, String> producer = KafkaSupport.openProducer(bootstrapServers, Map.of())) {
            KafkaSupport.send(producer, topic, 0, "a", "A1");
            KafkaSupport.send(producer, topic, 1, "b", "B1");
            KafkaSupport.send(producer, topic, 0, "a", "A2");
            KafkaSupport.send(producer, topic, 1, "b", "B2");
        }
        List<String> partition0 = new ArrayList<>();
        List<String> partition1 = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer =
                     KafkaSupport.openConsumer(bootstrapServers, KafkaSupport.newGroupId("cross"), Map.of())) {
            consumer.assign(List.of(new TopicPartition(topic, 0), new TopicPartition(topic, 1)));
            for (ConsumerRecord<String, String> record : KafkaSupport.pollUntilCount(consumer, 4, Duration.ofSeconds(20))) {
                if (record.partition() == 0) {
                    partition0.add(record.value());
                } else {
                    partition1.add(record.value());
                }
            }
        }
        CrossPartitionResult result = new CrossPartitionResult(
                topic,
                sendOrder,
                partition0,
                partition1,
                List.of("A1", "A2").equals(partition0) && List.of("B1", "B2").equals(partition1),
                "分区 0 里是 A1、A2，分区 1 里是 B1、B2。全局发送顺序 A1、B1、A2、B2 没有一个分区能单独表达。",
                "按 key 保序的前提是这个 key 始终进同一分区。中途改分区数会改变哈希取模的结果，旧 key 可能换分区，顺序从换分区那条开始就断了。"
        );
        log.info("跨分区顺序 topic={} p0={} p1={}", topic, partition0, partition1);
        return result;
    }

    /**
     * 只验证「乱序窗口」的配置能否被客户端接受，不制造网络失败。
     *
     * @return 三组配置的创建结果
     */
    public InflightConditionResult retryInflightCondition() {
        ConfigProbe unsafe = probe(false, "1", 6, 3);
        ConfigProbe idempotent = probe(true, "all", 5, 3);
        ConfigProbe idempotentTooMany = probe(true, "all", 6, 3);
        boolean matchesDoc = unsafe.started()
                && idempotent.started()
                && !idempotentTooMany.started()
                && "ConfigException".equals(idempotentTooMany.errorType());
        InflightConditionResult result = new InflightConditionResult(
                unsafe,
                idempotent,
                idempotentTooMany,
                false,
                "enable.idempotence=false 且 max.in.flight>1 且 retries>0：失败批次重试、后续批次先成功时，同一分区可能乱序。",
                matchesDoc,
                "幂等打开且 in-flight≤5 时顺序由协议保住。把 in-flight 调到 1 只在你关掉幂等、又要顺序时才有必要。",
                "本进程没有办法稳定地弄丢某一次 Produce 应答，所以结果里 actualReorderInjected=false，没有一份被打乱的样例消息。"
        );
        log.info("乱序条件 matchesDoc={} unsafeStarted={}", matchesDoc, unsafe.started());
        return result;
    }

    private ConfigProbe probe(boolean idempotence, String acks, int maxInFlight, int retries) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, idempotence);
        props.put(ProducerConfig.ACKS_CONFIG, acks);
        props.put(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, maxInFlight);
        props.put(ProducerConfig.RETRIES_CONFIG, retries);
        String name = "idempotence=" + idempotence + ",acks=" + acks + ",inflight=" + maxInFlight;
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
            return new ConfigProbe(name, true, null);
        } catch (ConfigException ex) {
            return new ConfigProbe(name, false, ex.getClass().getSimpleName());
        }
    }

    /**
     * @param topic         topic
     * @param key           消息键
     * @param partition     实际分区
     * @param singlePartition 10 条是否都在这个分区
     * @param sent          发送顺序
     * @param read          消费顺序
     * @param inSendOrder   两者是否一致
     * @param whatItShows   这个案例在演示什么
     * @param pitfall       容易错在哪里
     */
    public record SameKeyOrderResult(String topic,
                                     String key,
                                     int partition,
                                     boolean singlePartition,
                                     List<String> sent,
                                     List<String> read,
                                     boolean inSendOrder,
                                     String whatItShows,
                                     String pitfall) {
    }

    /**
     * @param topic          topic
     * @param sendOrder      发送顺序
     * @param partition0     分区 0 的消费顺序
     * @param partition1     分区 1 的消费顺序
     * @param perPartitionOk 分区内顺序是否保持
     * @param whatItShows    这个案例在演示什么
     * @param pitfall        容易错在哪里
     */
    public record CrossPartitionResult(String topic,
                                       List<String> sendOrder,
                                       List<String> partition0,
                                       List<String> partition1,
                                       boolean perPartitionOk,
                                       String whatItShows,
                                       String pitfall) {
    }

    /**
     * @param name      配置摘要
     * @param started   是否创建成功
     * @param errorType 失败时的异常类名
     */
    public record ConfigProbe(String name, boolean started, String errorType) {
    }

    /**
     * @param unsafeAccepted          关闭幂等且 in-flight&gt;1、retries&gt;0 是否能创建
     * @param idempotentAccepted      幂等 + in-flight=5 是否能创建
     * @param idempotentInflight6     幂等 + in-flight=6 的结果，应当拒绝
     * @param actualReorderInjected   是否真的注入了乱序；固定 false
     * @param reorderCondition        文档里的乱序条件
     * @param matchesDoc              三组配置是否符合文档
     * @param whatItShows             这个案例在演示什么
     * @param pitfall                 容易错在哪里
     */
    public record InflightConditionResult(ConfigProbe unsafeAccepted,
                                          ConfigProbe idempotentAccepted,
                                          ConfigProbe idempotentInflight6,
                                          boolean actualReorderInjected,
                                          String reorderCondition,
                                          boolean matchesDoc,
                                          String whatItShows,
                                          String pitfall) {
    }
}
