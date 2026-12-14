package com.xiesn.springboot.mq.kafka.advanced.support;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.RangeAssignor;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

/**
 * 案例共用的建 Topic、收发和轮询。
 * <p>
 * 默认消费者关闭自动提交，分配策略固定为 {@link RangeAssignor}（eager）。
 * 同一个消费组里的成员必须用同一套分配策略，否则协调器会拒绝加入。
 * 固定 eager 是为了让「加入第二个消费者后分配立刻变化」能在一次 rebalance 里观察完；
 * {@code CooperativeStickyAssignor} 会先 revoke 再分，测试里多一轮，不稳定因素更多。
 * </p>
 */
public final class KafkaSupport {

    private static final Logger log = LoggerFactory.getLogger(KafkaSupport.class);

    private static final Duration ADMIN_TIMEOUT = Duration.ofSeconds(30);

    private KafkaSupport() {
    }

    /**
     * 每次调用使用新 Topic，避免上次提交的 offset 污染这次观察。
     *
     * @param prefix 前缀，只用于日志里辨认案例
     * @return topic 名
     */
    public static String newTopicName(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * 新建指定分区数的 Topic，副本因子 1，适配单 broker。
     *
     * @param bootstrapServers broker 地址
     * @param topic            topic
     * @param partitions       分区数
     */
    public static void createTopic(String bootstrapServers, String topic, int partitions) {
        Map<String, Object> config = Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        try (AdminClient admin = AdminClient.create(config)) {
            NewTopic newTopic = new NewTopic(topic, partitions, (short) 1);
            try {
                admin.createTopics(List.of(newTopic)).all().get(ADMIN_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            } catch (ExecutionException ex) {
                if (ex.getCause() instanceof TopicExistsException) {
                    log.info("Topic 已存在，直接复用 topic={}", topic);
                    return;
                }
                throw new IllegalStateException("创建 Topic 失败: " + topic, ex);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("创建 Topic 被中断: " + topic, ex);
        } catch (TimeoutException ex) {
            throw new IllegalStateException("创建 Topic 超时: " + topic, ex);
        }
        log.info("已创建 Topic topic={} partitions={}", topic, partitions);
    }

    /**
     * 生产者基础配置：字符串序列化、acks=all、幂等开着。
     * <p>
     * 本模块不对比幂等开关，开着是为了重试时不要把「分区」案例搅乱。
     * 幂等的边界在 #122 单独演示。Kafka 3.0 起无冲突配置时幂等默认就是 true。
     * </p>
     *
     * @param bootstrapServers broker 地址
     * @return 可再覆盖的配置
     */
    public static Map<String, Object> producerConfigs(String bootstrapServers) {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        props.put(ProducerConfig.LINGER_MS_CONFIG, 0);
        // 常量名是 Kafka 源码里的拼写 ADPATIVE，不是 ADAPTIVE。配置键本身是 partitioner.adaptive.partitioning.enable。
        props.put(ProducerConfig.PARTITIONER_ADPATIVE_PARTITIONING_ENABLE_CONFIG, false);
        return props;
    }

    /**
     * 消费者基础配置：不自动提交、无位移时从最早读、经典消费组协议、RangeAssignor。
     *
     * @param bootstrapServers broker 地址
     * @param groupId          消费组；{@code assign} 手动指定分区时仍然要带组号，否则提交 offset 没有落点
     * @return 可再覆盖的配置
     */
    public static Map<String, Object> consumerConfigs(String bootstrapServers, String groupId) {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ALLOW_AUTO_CREATE_TOPICS_CONFIG, false);
        props.put(ConsumerConfig.GROUP_PROTOCOL_CONFIG, "classic");
        props.put(ConsumerConfig.PARTITION_ASSIGNMENT_STRATEGY_CONFIG, RangeAssignor.class.getName());
        props.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 100);
        return props;
    }

    /**
     * @param bootstrapServers broker 地址
     * @param overrides        覆盖项，同名键以后者为准
     * @return 用完必须关闭的生产者
     */
    public static KafkaProducer<String, String> openProducer(String bootstrapServers, Map<String, Object> overrides) {
        Map<String, Object> props = producerConfigs(bootstrapServers);
        props.putAll(overrides);
        return new KafkaProducer<>(props);
    }

    /**
     * @param bootstrapServers broker 地址
     * @param groupId          消费组
     * @param overrides        覆盖项
     * @return 用完必须关闭的消费者；不要跨线程调用它
     */
    public static KafkaConsumer<String, String> openConsumer(String bootstrapServers,
                                                              String groupId,
                                                              Map<String, Object> overrides) {
        Map<String, Object> props = consumerConfigs(bootstrapServers, groupId);
        props.putAll(overrides);
        return new KafkaConsumer<>(props);
    }

    /**
     * 同步发送。分区传 {@code null} 时走默认分区器；key 传 {@code null} 时走粘滞分区。
     *
     * @param producer  生产者
     * @param topic     topic
     * @param partition 显式分区，{@code null} 表示不指定
     * @param key       消息键，{@code null} 表示无 key
     * @param value     消息体
     * @return broker 实际写入的元数据（含分区和 offset）
     */
    public static RecordMetadata send(KafkaProducer<String, String> producer,
                                      String topic,
                                      Integer partition,
                                      String key,
                                      String value) {
        try {
            return producer.send(new ProducerRecord<>(topic, partition, key, value))
                    .get(ADMIN_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("发送被中断 topic=" + topic, ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new IllegalStateException("发送失败 topic=" + topic + " key=" + key, ex);
        }
    }

    /**
     * 在超时内反复 poll，直到凑够条数或时间耗尽。
     * <p>条数不够不抛异常，调用方自己断言，便于把「实际收到多少」写进案例结果。</p>
     *
     * @param consumer 已 subscribe 或 assign 的消费者
     * @param expected 期望条数
     * @param timeout  总等待时间
     * @return 按 poll 返回顺序拼接的记录
     */
    public static List<ConsumerRecord<String, String>> pollUntilCount(KafkaConsumer<String, String> consumer,
                                                                       int expected,
                                                                       Duration timeout) {
        List<ConsumerRecord<String, String>> all = new ArrayList<>();
        long deadline = System.nanoTime() + timeout.toNanos();
        while (all.size() < expected && System.nanoTime() < deadline) {
            long remainMs = Duration.ofNanos(deadline - System.nanoTime()).toMillis();
            if (remainMs <= 0) {
                break;
            }
            ConsumerRecords<String, String> polled = consumer.poll(Duration.ofMillis(Math.min(400, remainMs)));
            polled.forEach(all::add);
        }
        return all;
    }

    /**
     * 在固定窗口内把能 poll 到的都取走，用于断言「不应该再读到」。
     * <p>不能用 {@link #pollUntilCount} 做这件事：期望 0 条时那个方法会立刻返回。</p>
     *
     * @param consumer 消费者
     * @param window   窗口
     * @return 窗口内读到的记录
     */
    public static List<ConsumerRecord<String, String>> pollDuring(KafkaConsumer<String, String> consumer,
                                                                   Duration window) {
        List<ConsumerRecord<String, String>> all = new ArrayList<>();
        long deadline = System.nanoTime() + window.toNanos();
        while (System.nanoTime() < deadline) {
            long remainMs = Duration.ofNanos(deadline - System.nanoTime()).toMillis();
            if (remainMs <= 0) {
                break;
            }
            consumer.poll(Duration.ofMillis(Math.min(300, remainMs))).forEach(all::add);
        }
        return all;
    }

    /**
     * 轮流 poll 多个消费者，直到条件成立或超时。
     * <p>
     * rebalance 只有在成员调用 {@code poll} 时才会推进。只 poll 其中一个，
     * 另一个会看起来像「没分到分区」，其实是还没参加本轮同步。
     * </p>
     *
     * @param timeout   总等待时间
     * @param done      每轮 poll 之后检查；为 true 则返回
     * @param consumers 同一组或不同组均可，调用方保证不在别的线程使用它们
     */
    public static void pollUntil(Duration timeout,
                                 BooleanSupplier done,
                                 List<KafkaConsumer<String, String>> consumers) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            for (KafkaConsumer<String, String> consumer : consumers) {
                consumer.poll(Duration.ofMillis(200));
            }
            if (done.getAsBoolean()) {
                return;
            }
        }
        if (!done.getAsBoolean()) {
            throw new IllegalStateException("等待 Kafka 条件超时");
        }
    }

    /**
     * 新消费组号，避免和上次运行提交过的 offset 撞车。
     *
     * @param prefix 前缀
     * @return group.id
     */
    public static String newGroupId(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * @param closeable 可以为 null
     */
    public static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ex) {
            log.warn("关闭 Kafka 客户端失败: {}", ex.toString());
        }
    }

    /**
     * @param records 记录
     * @return value 列表，保持原顺序
     */
    public static List<String> values(List<ConsumerRecord<String, String>> records) {
        List<String> values = new ArrayList<>(records.size());
        for (ConsumerRecord<String, String> record : records) {
            values.add(record.value());
        }
        return values;
    }
}
