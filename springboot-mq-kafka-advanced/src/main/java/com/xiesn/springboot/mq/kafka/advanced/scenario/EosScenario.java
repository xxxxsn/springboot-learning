package com.xiesn.springboot.mq.kafka.advanced.scenario;

import com.xiesn.springboot.mq.kafka.advanced.support.KafkaSupport;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 消费-处理-生产放进同一个事务，也就是 exactly-once 语义（EOS）里的那一段。
 * <p>
 * 做法和 Spring Kafka 3.x 监听容器在 {@code EOSMode.V2} 下相同：处理成功时
 * {@code producer.sendOffsetsToTransaction(offsets, consumer.groupMetadata())}，
 * 再 {@code commitTransaction()}。offset 和下游消息同时可见。
 * abort 时下游对 {@code read_committed} 不可见，组 offset 也不往前走。
 * </p>
 * <p>
 * 这里的「恰好一次」只覆盖「输入 offset + 输出消息」这一对 Kafka 写入。
 * 处理过程如果改了数据库，数据库不在这个事务里，仍然可能重复，那是 #123 本地消息表要解决的事，本模块不做。
 * 消费本身仍是至少一次：abort 或进程崩溃后，输入会再投递。
 * </p>
 * <p>
 * 容易错的地方：abort 之后，当前这个消费者内存里的 position 已经在 poll 时往后移了，
 * 再 poll 是空的；组里提交的 offset 却还停在原来的地方。不 {@code seek} 回去的话，
 * 这个进程不再读，换一个同组进程却会重读。Spring 的 {@code DefaultAfterRollbackProcessor} 负责这次 seek。
 * </p>
 */
@Service
public class EosScenario {

    private static final Logger log = LoggerFactory.getLogger(EosScenario.class);

    private final String bootstrapServers;

    /**
     * @param bootstrapServers broker 地址
     */
    public EosScenario(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        this.bootstrapServers = bootstrapServers;
    }

    /**
     * 提交事务：下游 read_committed 看得到转换结果，同组新消费者不再读到输入。
     *
     * @return 输入、输出和重读情况
     */
    public EosResult commitPath() {
        return run(true);
    }

    /**
     * 中止事务：下游 read_committed 看不到，read_uncommitted 看得到；同组新消费者会把输入再读一遍。
     * 当前消费者不 seek 的话，自己的下一次 poll 是空的。
     *
     * @return 输入、输出和重读情况
     */
    public EosResult abortPath() {
        return run(false);
    }

    private EosResult run(boolean commit) {
        String input = KafkaSupport.newTopicName(commit ? "eos-in-ok" : "eos-in-abort");
        String output = KafkaSupport.newTopicName(commit ? "eos-out-ok" : "eos-out-abort");
        KafkaSupport.createTopic(bootstrapServers, input, 1);
        KafkaSupport.createTopic(bootstrapServers, output, 1);
        try (KafkaProducer<String, String> normal = KafkaSupport.openProducer(bootstrapServers, Map.of())) {
            KafkaSupport.send(normal, input, 0, "k", "in-1");
            KafkaSupport.send(normal, input, 0, "k", "in-2");
        }
        String groupId = KafkaSupport.newGroupId("eos");
        KafkaProducer<String, String> transactional = new KafkaProducer<>(transactionalProducer());
        KafkaConsumer<String, String> consumer = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of(
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed"
        ));
        try {
            transactional.initTransactions();
            consumer.subscribe(List.of(input));
            List<ConsumerRecord<String, String>> records =
                    KafkaSupport.pollUntilCount(consumer, 2, Duration.ofSeconds(20));
            if (records.size() < 2) {
                throw new IllegalStateException("EOS 没有读到输入: " + KafkaSupport.values(records));
            }
            transactional.beginTransaction();
            for (ConsumerRecord<String, String> record : records) {
                // 不在事务里对 future 做 get()：commit/abort 会自己把未完成的发送刷掉。
                // 在持有事务的线程上阻塞等待，缓冲区满时可能和 sender 线程互相等。
                transactional.send(new ProducerRecord<>(output, 0, record.key(), "out-" + record.value()));
            }
            transactional.sendOffsetsToTransaction(nextOffsets(records), consumer.groupMetadata());
            if (commit) {
                transactional.commitTransaction();
            } else {
                transactional.abortTransaction();
            }
            List<String> sameConsumerAgain =
                    KafkaSupport.values(KafkaSupport.pollDuring(consumer, Duration.ofSeconds(2)));
            // 先离开消费组，新消费者才能在 max.poll.interval 之内拿到分区。
            // 不关的话，新成员会一直等这个还占着分区、又不再 poll 的旧成员。
            KafkaSupport.closeQuietly(consumer);
            consumer = null;
            List<String> restartedInput = readInputAgain(input, groupId, commit);
            List<String> outputCommitted = readOutput(output, "read_committed", commit);
            List<String> outputUncommitted = readOutput(output, "read_uncommitted", true);
            boolean atomic = commit
                    ? List.of("out-in-1", "out-in-2").equals(outputCommitted)
                    && restartedInput.isEmpty()
                    && sameConsumerAgain.isEmpty()
                    : outputCommitted.isEmpty()
                    && List.of("out-in-1", "out-in-2").equals(outputUncommitted)
                    && List.of("in-1", "in-2").equals(restartedInput)
                    && sameConsumerAgain.isEmpty();
            EosResult result = new EosResult(
                    commit,
                    input,
                    output,
                    groupId,
                    KafkaSupport.values(records),
                    outputCommitted,
                    outputUncommitted,
                    sameConsumerAgain,
                    restartedInput,
                    atomic,
                    commit
                            ? "commit 后，下游 read_committed 看到 out-in-1/out-in-2，同组新消费者的输入 offset 已经越过这两条。"
                            : "abort 后，下游 read_committed 看不到输出，read_uncommitted 看得到；组 offset 没提交，新消费者把 in-1/in-2 又读了一遍。",
                    "当前消费者 abort 后如果不 seek，自己再 poll 是空的，因为 position 在第一次 poll 已经往后移了。自动提交必须关掉，否则 offset 会在事务外被提前提交。"
            );
            log.info("EOS commit={} atomic={} outputCommitted={} restarted={}",
                    commit, atomic, outputCommitted, restartedInput);
            return result;
        } finally {
            KafkaSupport.closeQuietly(consumer);
            KafkaSupport.closeQuietly(transactional);
        }
    }

    /**
     * 同组新消费者。提交成功时期望空；中止时期望把输入再读出来。
     * <p>先等到分区分配，避免把「还没入组」误判成「offset 已经提交」。</p>
     */
    private List<String> readInputAgain(String input, String groupId, boolean committed) {
        try (KafkaConsumer<String, String> consumer = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of(
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed"
        ))) {
            consumer.subscribe(List.of(input));
            List<String> values = new ArrayList<>();
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            long assignedAt = -1L;
            while (System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(300)).forEach(record -> values.add(record.value()));
                if (assignedAt < 0 && !consumer.assignment().isEmpty()) {
                    assignedAt = System.nanoTime();
                }
                if (!committed && values.size() >= 2) {
                    break;
                }
                if (committed && assignedAt > 0
                        && System.nanoTime() - assignedAt > Duration.ofSeconds(2).toNanos()) {
                    break;
                }
            }
            if (assignedAt < 0) {
                throw new IllegalStateException("同组新消费者没有分到分区，不能据此判断 offset 有没有提交");
            }
            return values;
        }
    }

    private List<String> readOutput(String output, String isolation, boolean expectData) {
        Map<String, Object> overrides = Map.of(ConsumerConfig.ISOLATION_LEVEL_CONFIG, isolation);
        try (KafkaConsumer<String, String> consumer =
                     KafkaSupport.openConsumer(bootstrapServers, KafkaSupport.newGroupId("eos-out"), overrides)) {
            consumer.assign(List.of(new TopicPartition(output, 0)));
            if (expectData) {
                return KafkaSupport.values(KafkaSupport.pollUntilCount(consumer, 2, Duration.ofSeconds(10)));
            }
            return KafkaSupport.values(KafkaSupport.pollDuring(consumer, Duration.ofSeconds(3)));
        }
    }

    private static Map<TopicPartition, OffsetAndMetadata> nextOffsets(List<ConsumerRecord<String, String>> records) {
        Map<TopicPartition, OffsetAndMetadata> offsets = new HashMap<>();
        for (ConsumerRecord<String, String> record : records) {
            TopicPartition partition = new TopicPartition(record.topic(), record.partition());
            long next = record.offset() + 1;
            OffsetAndMetadata existing = offsets.get(partition);
            if (existing == null || next > existing.offset()) {
                offsets.put(partition, new OffsetAndMetadata(next));
            }
        }
        return offsets;
    }

    private Map<String, Object> transactionalProducer() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        props.put(ProducerConfig.TRANSACTIONAL_ID_CONFIG, "eos-" + UUID.randomUUID());
        return props;
    }

    /**
     * @param committed            这次走的是提交还是中止
     * @param inputTopic           输入 topic
     * @param outputTopic          输出 topic
     * @param groupId              消费组
     * @param input                第一次读到的输入
     * @param outputCommitted      下游 read_committed
     * @param outputUncommitted    下游 read_uncommitted
     * @param sameConsumerAgain    不 seek 时，原消费者再次 poll 的结果
     * @param restartedInput       同组新消费者读到的输入
     * @param atomic              offset 和输出是否一起生效或一起取消
     * @param whatItShows          这个案例在演示什么
     * @param pitfall              容易错在哪里
     */
    public record EosResult(boolean committed,
                            String inputTopic,
                            String outputTopic,
                            String groupId,
                            List<String> input,
                            List<String> outputCommitted,
                            List<String> outputUncommitted,
                            List<String> sameConsumerAgain,
                            List<String> restartedInput,
                            boolean atomic,
                            String whatItShows,
                            String pitfall) {
    }
}
