package com.xiesn.springboot.mq.kafka.scenario;

import com.xiesn.springboot.mq.kafka.support.KafkaSupport;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * seek 案例：没分配到分区就 seek 会失败；分配之后可以跳到指定 offset，也可以回到开头重放。
 * <p>
 * {@code seek} 改的是这个消费者进程里的拉取位置，不会改消费组已经提交的 offset。
 * 另一个进程用同一 group.id 启动时，仍然从提交点开始，看不到这次 seek。
 * 要让别的实例也重放，得提交 seek 之后的新位置，或者换一个没有提交点的组。
 * </p>
 */
@Service
public class SeekScenario {

    private static final Logger log = LoggerFactory.getLogger(SeekScenario.class);

    private final String bootstrapServers;

    /**
     * @param bootstrapServers {@code spring.kafka.bootstrap-servers}
     */
    public SeekScenario(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        this.bootstrapServers = bootstrapServers;
    }

    /**
     * 5 条消息落在分区 0。先演示未分配就 seek，再跳到 offset 2，最后 {@code seekToBeginning} 重放。
     * <p>
     * 用 {@code assign} 而不是 {@code subscribe}：seek 要求分区已经在本地分配集合里。
     * subscribe 的分配要等 poll 触发 rebalance，在 {@code onPartitionsAssigned} 之外调用 seek 会抛
     * {@link IllegalStateException}，或者被下一次分配覆盖。
     * </p>
     *
     * @return seek 前后读到的 offset
     */
    public SeekResult replay() {
        String topic = KafkaSupport.newTopicName("seek");
        KafkaSupport.createTopic(bootstrapServers, topic, 1);
        try (KafkaProducer<String, String> producer = KafkaSupport.openProducer(bootstrapServers, java.util.Map.of())) {
            for (int i = 0; i < 5; i++) {
                KafkaSupport.send(producer, topic, 0, "k", "m" + i);
            }
        }
        TopicPartition partition = new TopicPartition(topic, 0);
        try (KafkaConsumer<String, String> consumer =
                     KafkaSupport.openConsumer(bootstrapServers, KafkaSupport.newGroupId("seek"), java.util.Map.of())) {
            String seekBeforeAssign = seekBeforeAssignment(consumer, partition);
            consumer.assign(List.of(partition));
            consumer.seek(partition, 2);
            List<ConsumerRecord<String, String>> fromTwo = KafkaSupport.pollUntilCount(consumer, 3, Duration.ofSeconds(20));
            consumer.seekToBeginning(List.of(partition));
            List<ConsumerRecord<String, String>> fromStart = KafkaSupport.pollUntilCount(consumer, 5, Duration.ofSeconds(20));
            SeekResult result = new SeekResult(
                    topic,
                    seekBeforeAssign,
                    offsets(fromTwo),
                    KafkaSupport.values(fromTwo),
                    offsets(fromStart),
                    KafkaSupport.values(fromStart),
                    "IllegalStateException".equals(seekBeforeAssign)
                            && List.of(2L, 3L, 4L).equals(offsets(fromTwo))
                            && List.of(0L, 1L, 2L, 3L, 4L).equals(offsets(fromStart)),
                    "assign 之后 seek 到指定 offset，下一次 poll 从那里读；seekToBeginning 从分区开头重放。",
                    "seek 不改已提交的组 offset。没分配就 seek 会抛 IllegalStateException；subscribe 模式下要在 onPartitionsAssigned 里 seek，否则下一轮分配会把位置盖掉。"
            );
            log.info("seek topic={} beforeAssign={} fromTwo={} fromStart={}",
                    topic, seekBeforeAssign, result.offsetsFromTwo(), result.offsetsFromStart());
            return result;
        }
    }

    private static String seekBeforeAssignment(KafkaConsumer<String, String> consumer, TopicPartition partition) {
        try {
            consumer.seek(partition, 0);
            return "未抛异常";
        } catch (IllegalStateException ex) {
            return ex.getClass().getSimpleName();
        }
    }

    private static List<Long> offsets(List<ConsumerRecord<String, String>> records) {
        List<Long> offsets = new ArrayList<>(records.size());
        for (ConsumerRecord<String, String> record : records) {
            offsets.add(record.offset());
        }
        return offsets;
    }

    /**
     * @param topic              topic
     * @param seekBeforeAssign   未分配时 seek 的结果，正常是 IllegalStateException
     * @param offsetsFromTwo     seek(2) 之后读到的 offset
     * @param valuesFromTwo      对应的 value
     * @param offsetsFromStart   回到开头后读到的 offset
     * @param valuesFromStart    对应的 value
     * @param observed           三步是否都符合预期
     * @param whatItShows        这个案例在演示什么
     * @param pitfall            容易错在哪里
     */
    public record SeekResult(String topic,
                             String seekBeforeAssign,
                             List<Long> offsetsFromTwo,
                             List<String> valuesFromTwo,
                             List<Long> offsetsFromStart,
                             List<String> valuesFromStart,
                             boolean observed,
                             String whatItShows,
                             String pitfall) {
    }
}
