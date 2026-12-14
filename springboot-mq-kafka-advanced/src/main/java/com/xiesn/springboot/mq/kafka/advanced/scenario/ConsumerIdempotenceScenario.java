package com.xiesn.springboot.mq.kafka.advanced.scenario;

import com.xiesn.springboot.mq.kafka.advanced.support.InMemoryConsumedIdStore;
import com.xiesn.springboot.mq.kafka.advanced.support.KafkaSupport;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * 消费端按业务号去重。存储只在内存里，用来和生产者幂等、offset 提交区分开。
 * <p>
 * 至少一次投递下，同一条业务消息可能 poll 到多次（seek、rebalance、处理成功但 offset 没提交）。
 * 判断依据必须是消息里的业务号。offset 会变，不能拿来当幂等键。
 * </p>
 */
@Service
public class ConsumerIdempotenceScenario {

    private static final Logger log = LoggerFactory.getLogger(ConsumerIdempotenceScenario.class);

    private final String bootstrapServers;

    /**
     * @param bootstrapServers broker 地址
     */
    public ConsumerIdempotenceScenario(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        this.bootstrapServers = bootstrapServers;
    }

    /**
     * 同一条消息 seek 回开头再读：内存仓库认得出，副作用只记一次。
     * 换一个新仓库模拟进程重启：同一业务号会再执行。
     *
     * @return 三次处理各自产生的副作用次数
     */
    public MemoryIdempotenceResult replayThenRestart() {
        String topic = KafkaSupport.newTopicName("biz-idem");
        KafkaSupport.createTopic(bootstrapServers, topic, 1);
        try (KafkaProducer<String, String> producer = KafkaSupport.openProducer(bootstrapServers, Map.of())) {
            KafkaSupport.send(producer, topic, 0, "pay", "pay-1");
        }
        TopicPartition partition = new TopicPartition(topic, 0);
        InMemoryConsumedIdStore store = new InMemoryConsumedIdStore();
        try (KafkaConsumer<String, String> consumer =
                     KafkaSupport.openConsumer(bootstrapServers, KafkaSupport.newGroupId("biz"), Map.of())) {
            consumer.assign(List.of(partition));
            int first = apply(consumer, store);
            consumer.seekToBeginning(List.of(partition));
            int second = apply(consumer, store);
            InMemoryConsumedIdStore restarted = new InMemoryConsumedIdStore();
            consumer.seekToBeginning(List.of(partition));
            int afterRestart = apply(consumer, restarted);
            MemoryIdempotenceResult result = new MemoryIdempotenceResult(
                    topic,
                    "pay-1",
                    store.location(),
                    first,
                    second,
                    afterRestart,
                    first == 1 && second == 0 && afterRestart == 1,
                    "同一进程里，业务号 pay-1 第二次投递不再执行副作用。新的内存仓库等于重启，认不出这个号，副作用又发生了一次。",
                    "这层去重和 enable.idempotence、和 offset 提交都不是一回事。内存实现重启即丢；要跨进程生效，得把业务号的唯一约束放到数据库或别的外部存储，并且和业务写入放在一起。"
            );
            log.info("消费端幂等 topic={} first={} second={} afterRestart={}",
                    topic, first, second, afterRestart);
            return result;
        }
    }

    private int apply(KafkaConsumer<String, String> consumer, InMemoryConsumedIdStore store) {
        List<ConsumerRecord<String, String>> records =
                KafkaSupport.pollUntilCount(consumer, 1, Duration.ofSeconds(20));
        if (records.isEmpty()) {
            throw new IllegalStateException("业务幂等案例没有读到消息");
        }
        String messageId = records.get(0).value();
        if (store.markIfFirst(messageId)) {
            return 1;
        }
        return 0;
    }

    /**
     * @param topic          topic
     * @param messageId      业务号
     * @param storage        存储位置
     * @param firstEffect    第一次投递的副作用次数
     * @param secondEffect   同一仓库下重放的副作用次数
     * @param afterRestart   新仓库（模拟重启）的副作用次数
     * @param memoryOnly     是否符合「进程内去重、重启失效」
     * @param whatItShows    这个案例在演示什么
     * @param pitfall        容易错在哪里
     */
    public record MemoryIdempotenceResult(String topic,
                                          String messageId,
                                          String storage,
                                          int firstEffect,
                                          int secondEffect,
                                          int afterRestart,
                                          boolean memoryOnly,
                                          String whatItShows,
                                          String pitfall) {
    }
}
