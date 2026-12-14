package com.xiesn.springboot.mq.kafka.scenario;

import com.xiesn.springboot.mq.kafka.support.KafkaSupport;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 分区案例：相同 key 进同一分区；没有 key 时不是逐条轮询。
 * <p>
 * Kafka 3.3 起默认分区器是 {@code BuiltInPartitioner}（KIP-794），不再是老文档里的逐条 round-robin：
 * </p>
 * <ul>
 *     <li>记录上指定了 partition：就用这个分区，key 的哈希被忽略。</li>
 *     <li>没有指定 partition 但有 key：{@code murmur2(key) % 分区数}，同一 key 字节序列永远进同一分区。</li>
 *     <li>partition 和 key 都没有：粘在当前分区上写，累计字节达到 {@code batch.size} 才换下一个分区。</li>
 * </ul>
 * <p>容易错的地方：把「没有 key」当成 round-robin，短时间内一批小消息会全部堆在同一个分区。</p>
 */
@Service
public class PartitionScenario {

    private static final Logger log = LoggerFactory.getLogger(PartitionScenario.class);

    private static final int PARTITION_COUNT = 4;

    private final String bootstrapServers;

    /**
     * @param bootstrapServers {@code spring.kafka.bootstrap-servers}
     */
    public PartitionScenario(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        this.bootstrapServers = bootstrapServers;
    }

    /**
     * 同一 key 多次发送落在同一分区；不同 key 按哈希散开；显式分区覆盖 key。
     * <p>发生条件：生产者没有在 {@code ProducerRecord} 里指定 partition，且 key 序列化结果不变。</p>
     *
     * @return 每个 key 实际落到的分区
     */
    public SameKeyResult sameKey() {
        String topic = KafkaSupport.newTopicName("part-key");
        KafkaSupport.createTopic(bootstrapServers, topic, PARTITION_COUNT);
        String stableKey = "order-1001";
        try (KafkaProducer<String, String> producer = KafkaSupport.openProducer(bootstrapServers, Map.of())) {
            List<Integer> sameKeyPartitions = sendSameKey(producer, topic, stableKey);
            Map<String, Integer> keyToPartition = sendDifferentKeys(producer, topic);
            int hashed = sameKeyPartitions.get(0);
            int explicit = (hashed + 1) % PARTITION_COUNT;
            RecordMetadata overridden = KafkaSupport.send(producer, topic, explicit, stableKey, "override");
            SameKeyResult result = new SameKeyResult(
                    topic,
                    PARTITION_COUNT,
                    stableKey,
                    sameKeyPartitions,
                    distinct(sameKeyPartitions) == 1,
                    keyToPartition,
                    distinct(new ArrayList<>(keyToPartition.values())),
                    explicit,
                    overridden.partition(),
                    overridden.partition() == explicit,
                    "相同 key 的 murmur2 哈希对分区数取模，重复发送仍进同一分区；不同 key 可以进不同分区。",
                    "ProducerRecord 如果带了 partition，key 的哈希不再参与选择。业务上想按 key 保序，就不要同时写死分区号。"
            );
            log.info("相同 key 分区案例 topic={} key={} partition={} distinctKeys={}",
                    topic, stableKey, hashed, result.distinctPartitionsForDifferentKeys());
            return result;
        }
    }

    /**
     * 无 key 的两条对照：默认 batch.size 下短消息粘在一个分区；batch.size=1 时累计字节立刻越过阈值，分区会换。
     * <p>
     * 换分区的条件是「写到当前粘滞分区的字节数 ≥ batch.size」，不是「发送了一次」或「flush 了一次」。
     * 同步 {@code send().get()} 等到了 ack，也不会因此换分区。
     * </p>
     *
     * @return 两次发送各自的分区序列
     */
    public NoKeyResult noKey() {
        String topic = KafkaSupport.newTopicName("part-nokey");
        KafkaSupport.createTopic(bootstrapServers, topic, PARTITION_COUNT);
        List<Integer> sticky = sendWithoutKey(topic, 16 * 1024, 6);
        List<Integer> switched = sendWithoutKey(topic, 1, 24);
        NoKeyResult result = new NoKeyResult(
                topic,
                PARTITION_COUNT,
                16 * 1024,
                sticky,
                distinct(sticky) == 1,
                1,
                switched,
                distinct(switched),
                distinct(switched) >= 2,
                "没有 key 时粘滞在一个分区，写满 batch.size 才换。短消息、大 batch 会全部进同一分区。",
                "老资料里的 round-robin 只属于 Kafka 2.4 之前。现在用无 key 消息做负载均衡，短时间内并不会摊开。"
        );
        log.info("无 key 分区案例 topic={} stickyDistinct={} smallBatchDistinct={}",
                topic, distinct(sticky), distinct(switched));
        return result;
    }

    private List<Integer> sendSameKey(KafkaProducer<String, String> producer, String topic, String key) {
        List<Integer> partitions = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            partitions.add(KafkaSupport.send(producer, topic, null, key, "same-" + i).partition());
        }
        return partitions;
    }

    private Map<String, Integer> sendDifferentKeys(KafkaProducer<String, String> producer, String topic) {
        Map<String, Integer> keyToPartition = new LinkedHashMap<>();
        for (int i = 0; i < 12; i++) {
            String key = "user-" + i;
            keyToPartition.put(key, KafkaSupport.send(producer, topic, null, key, "v" + i).partition());
        }
        return keyToPartition;
    }

    private List<Integer> sendWithoutKey(String topic, int batchSize, int count) {
        Map<String, Object> overrides = Map.of(ProducerConfig.BATCH_SIZE_CONFIG, batchSize);
        try (KafkaProducer<String, String> producer = KafkaSupport.openProducer(bootstrapServers, overrides)) {
            List<Integer> partitions = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                // key 传 null：走粘滞分区，不走 murmur2。
                partitions.add(KafkaSupport.send(producer, topic, null, null, "nokey-" + batchSize + "-" + i).partition());
            }
            return partitions;
        }
    }

    private static int distinct(List<Integer> values) {
        return (int) values.stream().distinct().count();
    }

    /**
     * @param topic                                topic
     * @param partitionCount                       分区数
     * @param key                                  重复发送的 key
     * @param partitionsForSameKey                 该 key 每次发送的分区
     * @param samePartition                        是否始终同一分区
     * @param keyToPartition                       不同 key 的落点
     * @param distinctPartitionsForDifferentKeys   不同 key 覆盖了几个分区
     * @param explicitPartition                    故意指定的分区
     * @param explicitPartitionActual              broker 实际写入的分区
     * @param explicitPartitionOverridesKey        显式分区是否盖过了 key
     * @param whatItShows                          这个案例在演示什么
     * @param pitfall                              容易错在哪里
     */
    public record SameKeyResult(String topic,
                                int partitionCount,
                                String key,
                                List<Integer> partitionsForSameKey,
                                boolean samePartition,
                                Map<String, Integer> keyToPartition,
                                int distinctPartitionsForDifferentKeys,
                                int explicitPartition,
                                int explicitPartitionActual,
                                boolean explicitPartitionOverridesKey,
                                String whatItShows,
                                String pitfall) {
    }

    /**
     * @param topic                     topic
     * @param partitionCount            分区数
     * @param stickyBatchSize           粘滞对照使用的 batch.size
     * @param stickyPartitions          大 batch 下每条消息的分区
     * @param stickyHeldOnePartition    是否粘在一个分区
     * @param smallBatchSize            触发换分区的 batch.size
     * @param smallBatchPartitions      小 batch 下每条消息的分区
     * @param smallBatchDistinctPartitions 小 batch 覆盖的分区数
     * @param switchedAfterBatchFull    是否观察到换分区
     * @param whatItShows               这个案例在演示什么
     * @param pitfall                   容易错在哪里
     */
    public record NoKeyResult(String topic,
                              int partitionCount,
                              int stickyBatchSize,
                              List<Integer> stickyPartitions,
                              boolean stickyHeldOnePartition,
                              int smallBatchSize,
                              List<Integer> smallBatchPartitions,
                              int smallBatchDistinctPartitions,
                              boolean switchedAfterBatchFull,
                              String whatItShows,
                              String pitfall) {
    }
}
