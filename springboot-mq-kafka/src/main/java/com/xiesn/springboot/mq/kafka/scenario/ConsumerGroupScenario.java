package com.xiesn.springboot.mq.kafka.scenario;

import com.xiesn.springboot.mq.kafka.support.KafkaSupport;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 消费组案例：组内分摊分区，组间各拿全量；消费者比分区多时有人空闲；rebalance 前后分配变化。
 * <p>
 * 订阅（{@code subscribe}）才会进组。{@code assign} 只是自己读指定分区，不参与 rebalance，
 * 本类全部用 subscribe。分区数在建 Topic 时定死，消费者个数不会把分区拆得更细。
 * </p>
 */
@Service
public class ConsumerGroupScenario {

    private static final Logger log = LoggerFactory.getLogger(ConsumerGroupScenario.class);

    private static final Duration WAIT = Duration.ofSeconds(20);

    private final String bootstrapServers;

    /**
     * @param bootstrapServers {@code spring.kafka.bootstrap-servers}
     */
    public ConsumerGroupScenario(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        this.bootstrapServers = bootstrapServers;
    }

    /**
     * 同一消费组的两个消费者分摊两个分区，消息不交叉。
     * <p>
     * 分配稳定之后才写入。earliest 只决定「没有提交点时从哪开始」，
     * 不保证两个成员同时入组前不会有人先把已有消息读走。
     * </p>
     *
     * @return 每个消费者分到的分区和消息
     */
    public ShareResult share() {
        String topic = KafkaSupport.newTopicName("grp-share");
        KafkaSupport.createTopic(bootstrapServers, topic, 2);
        String groupId = KafkaSupport.newGroupId("share");
        try (KafkaConsumer<String, String> first = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of());
             KafkaConsumer<String, String> second = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of())) {
            first.subscribe(List.of(topic));
            second.subscribe(List.of(topic));
            // 先等分配稳定再写入。若先写再入组，第一个成员可能短暂拿到全部分区并把消息读走，
            // 未提交的 offset 会在 rebalance 后被第二个成员再读一遍，看起来像「没分担」。
            KafkaSupport.pollUntil(WAIT, () -> assignedOneEach(first, second), List.of(first, second));
            produceToPartitions(topic, Map.of(0, List.of("p0-a", "p0-b"), 1, List.of("p1-a", "p1-b")));
            List<String> firstValues = new ArrayList<>();
            List<String> secondValues = new ArrayList<>();
            long deadline = System.nanoTime() + WAIT.toNanos();
            while (System.nanoTime() < deadline && firstValues.size() + secondValues.size() < 4) {
                first.poll(Duration.ofMillis(200)).forEach(record -> firstValues.add(record.value()));
                second.poll(Duration.ofMillis(200)).forEach(record -> secondValues.add(record.value()));
            }
            ShareResult result = new ShareResult(
                    topic,
                    groupId,
                    partitionsOf(first),
                    partitionsOf(second),
                    firstValues,
                    secondValues,
                    disjoint(first.assignment(), second.assignment()),
                    "同一消费组里，一个分区同一时刻只会被一个成员消费，消息在组内只出现一次。",
                    "两个消费者不会各自收到全量。想要广播，要换 group.id，而不是在同一组里多加实例。"
            );
            log.info("同组分担 topic={} group={} first={} second={}",
                    topic, groupId, result.firstPartitions(), result.secondPartitions());
            return result;
        }
    }

    /**
     * 两个消费组各有一个消费者，各自读到全部消息。
     *
     * @return 两组分别读到的 value
     */
    public BroadcastResult broadcast() {
        String topic = KafkaSupport.newTopicName("grp-broadcast");
        KafkaSupport.createTopic(bootstrapServers, topic, 1);
        produceToPartitions(topic, Map.of(0, List.of("m1", "m2", "m3")));
        String groupA = KafkaSupport.newGroupId("broadcast-a");
        String groupB = KafkaSupport.newGroupId("broadcast-b");
        List<String> valuesA = consumeAll(topic, groupA, 3);
        List<String> valuesB = consumeAll(topic, groupB, 3);
        BroadcastResult result = new BroadcastResult(
                topic,
                groupA,
                groupB,
                valuesA,
                valuesB,
                valuesA.equals(List.of("m1", "m2", "m3")) && valuesB.equals(valuesA),
                "offset 按消费组保存。另一个 group.id 没有用过这份提交，会按自己的 auto.offset.reset 再读一遍。",
                "同组扩容是分担，不是复制。复制给另一条业务线时要新建消费组。"
        );
        log.info("不同组广播 topic={} groupA={} groupB={}", topic, groupA, groupB);
        return result;
    }

    /**
     * 2 个分区、3 个消费者：恰好一个消费者分配结果为空，并且它已经走过一次分配回调。
     * <p>
     * 还没入组时 {@code assignment()} 也是空的，单看空集合分不清「空闲」和「还没加入」。
     * 这里要求空闲成员的 {@code onPartitionsAssigned} 至少触发过一次，空集合才算 rebalance 的结果。
     * </p>
     *
     * @return 三个成员的分区
     */
    public IdleResult idle() {
        String topic = KafkaSupport.newTopicName("grp-idle");
        KafkaSupport.createTopic(bootstrapServers, topic, 2);
        String groupId = KafkaSupport.newGroupId("idle");
        AssignmentTrace first = new AssignmentTrace();
        AssignmentTrace second = new AssignmentTrace();
        AssignmentTrace third = new AssignmentTrace();
        try (KafkaConsumer<String, String> c1 = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of());
             KafkaConsumer<String, String> c2 = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of());
             KafkaConsumer<String, String> c3 = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of())) {
            c1.subscribe(List.of(topic), first);
            c2.subscribe(List.of(topic), second);
            c3.subscribe(List.of(topic), third);
            KafkaSupport.pollUntil(WAIT, () -> idleStable(first, second, third), List.of(c1, c2, c3));
            IdleResult result = new IdleResult(
                    topic,
                    groupId,
                    2,
                    3,
                    first.partitions(),
                    second.partitions(),
                    third.partitions(),
                    idleCount(first, second, third) == 1,
                    "分区是分配单位。消费者数量超过分区数时，多出来的成员分不到分区，poll 永远拿不到这个 Topic 的消息。",
                    "把消费者从 2 加到 3 不会提高这个 2 分区 Topic 的并行度。要并行得先加分区。"
            );
            log.info("空闲消费者 topic={} assignments={},{},{}",
                    topic, result.firstPartitions(), result.secondPartitions(), result.thirdPartitions());
            return result;
        }
    }

    /**
     * 先让一个消费者拿走全部 3 个分区，再加入第二个，观察分配被拆开。
     * <p>
     * 这是本模块里能稳定看完的 rebalance：broker 上 {@code group.initial.rebalance.delay.ms=0}，
     * 客户端用 RangeAssignor。只演示分配变化，不在 rebalance 中途夹带消息断言。
     * 消费者进程被杀掉之后的再均衡取决于会话超时，这里不模拟，避免把案例做成碰运气。
     * </p>
     *
     * @return rebalance 前后的分区列表
     */
    public RebalanceResult rebalance() {
        String topic = KafkaSupport.newTopicName("grp-rebalance");
        KafkaSupport.createTopic(bootstrapServers, topic, 3);
        String groupId = KafkaSupport.newGroupId("rebalance");
        try (KafkaConsumer<String, String> first = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of())) {
            first.subscribe(List.of(topic));
            KafkaSupport.pollUntil(WAIT, () -> first.assignment().size() == 3, List.of(first));
            List<Integer> before = partitionsOf(first);
            try (KafkaConsumer<String, String> second = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of())) {
                second.subscribe(List.of(topic));
                KafkaSupport.pollUntil(WAIT,
                        () -> !second.assignment().isEmpty() && first.assignment().size() < 3,
                        List.of(first, second));
                RebalanceResult result = new RebalanceResult(
                        topic,
                        groupId,
                        before,
                        partitionsOf(first),
                        partitionsOf(second),
                        disjoint(first.assignment(), second.assignment()),
                        unionSize(first.assignment(), second.assignment()) == 3,
                        true,
                        "新成员 poll 进组后触发 rebalance，原成员必须继续 poll 才会让出分区。让出之前它仍持有全部分区。",
                        "只启动第二个消费者、却不再 poll 第一个，协调器完不成这一轮同步，分配会一直停在旧结果。进程崩溃后的再均衡还要等 session.timeout.ms，本案例没有覆盖那种时机。"
                );
                log.info("rebalance topic={} before={} afterFirst={} afterSecond={}",
                        topic, result.before(), result.afterFirst(), result.afterSecond());
                return result;
            }
        }
    }

    private void produceToPartitions(String topic, Map<Integer, List<String>> byPartition) {
        try (KafkaProducer<String, String> producer = KafkaSupport.openProducer(bootstrapServers, Map.of())) {
            for (Map.Entry<Integer, List<String>> entry : byPartition.entrySet()) {
                for (String value : entry.getValue()) {
                    KafkaSupport.send(producer, topic, entry.getKey(), "k" + entry.getKey(), value);
                }
            }
        }
    }

    private List<String> consumeAll(String topic, String groupId, int expected) {
        try (KafkaConsumer<String, String> consumer = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of())) {
            consumer.subscribe(List.of(topic));
            return KafkaSupport.values(KafkaSupport.pollUntilCount(consumer, expected, WAIT));
        }
    }

    private static boolean assignedOneEach(KafkaConsumer<String, String> first,
                                           KafkaConsumer<String, String> second) {
        return first.assignment().size() == 1
                && second.assignment().size() == 1
                && disjoint(first.assignment(), second.assignment());
    }

    private static boolean idleStable(AssignmentTrace first, AssignmentTrace second, AssignmentTrace third) {
        if (first.callbacks() < 1 || second.callbacks() < 1 || third.callbacks() < 1) {
            return false;
        }
        return idleCount(first, second, third) == 1 && union(first, second, third).size() == 2;
    }

    private static int idleCount(AssignmentTrace first, AssignmentTrace second, AssignmentTrace third) {
        int idle = 0;
        if (first.partitions().isEmpty()) {
            idle++;
        }
        if (second.partitions().isEmpty()) {
            idle++;
        }
        if (third.partitions().isEmpty()) {
            idle++;
        }
        return idle;
    }

    private static Set<Integer> union(AssignmentTrace first, AssignmentTrace second, AssignmentTrace third) {
        Set<Integer> all = new TreeSet<>();
        all.addAll(first.partitions());
        all.addAll(second.partitions());
        all.addAll(third.partitions());
        return all;
    }

    private static List<Integer> partitionsOf(KafkaConsumer<String, String> consumer) {
        List<Integer> partitions = new ArrayList<>();
        for (TopicPartition partition : consumer.assignment()) {
            partitions.add(partition.partition());
        }
        partitions.sort(Integer::compareTo);
        return partitions;
    }

    private static boolean disjoint(Set<TopicPartition> left, Set<TopicPartition> right) {
        for (TopicPartition partition : left) {
            if (right.contains(partition)) {
                return false;
            }
        }
        return true;
    }

    private static int unionSize(Set<TopicPartition> left, Set<TopicPartition> right) {
        Set<TopicPartition> all = new LinkedHashSet<>(left);
        all.addAll(right);
        return all.size();
    }

    /**
     * 记下 onPartitionsAssigned 的次数和最后一次分配。
     * <p>回调在 poll 线程里执行，本案例的 poll 都在调用线程，没有额外同步。</p>
     */
    private static final class AssignmentTrace implements org.apache.kafka.clients.consumer.ConsumerRebalanceListener {

        private int callbacks;
        private List<Integer> partitions = List.of();

        @Override
        public void onPartitionsRevoked(Collection<TopicPartition> partitions) {
            // 本案例只观察分配结果，revoke 不单独展示。
        }

        @Override
        public void onPartitionsAssigned(Collection<TopicPartition> assigned) {
            callbacks++;
            List<Integer> next = new ArrayList<>();
            for (TopicPartition partition : assigned) {
                next.add(partition.partition());
            }
            next.sort(Integer::compareTo);
            this.partitions = List.copyOf(next);
        }

        private int callbacks() {
            return callbacks;
        }

        private List<Integer> partitions() {
            return partitions;
        }
    }

    /**
     * @param topic            topic
     * @param groupId          消费组
     * @param firstPartitions  第一个消费者的分区
     * @param secondPartitions 第二个消费者的分区
     * @param firstValues      第一个消费者读到的消息
     * @param secondValues     第二个消费者读到的消息
     * @param assignmentsDisjoint 分区是否没有交集
     * @param whatItShows      这个案例在演示什么
     * @param pitfall          容易错在哪里
     */
    public record ShareResult(String topic,
                              String groupId,
                              List<Integer> firstPartitions,
                              List<Integer> secondPartitions,
                              List<String> firstValues,
                              List<String> secondValues,
                              boolean assignmentsDisjoint,
                              String whatItShows,
                              String pitfall) {
    }

    /**
     * @param topic         topic
     * @param groupA        第一组
     * @param groupB        第二组
     * @param valuesA       第一组读到的消息
     * @param valuesB       第二组读到的消息
     * @param bothFull      两组是否都读到了全量
     * @param whatItShows   这个案例在演示什么
     * @param pitfall       容易错在哪里
     */
    public record BroadcastResult(String topic,
                                  String groupA,
                                  String groupB,
                                  List<String> valuesA,
                                  List<String> valuesB,
                                  boolean bothFull,
                                  String whatItShows,
                                  String pitfall) {
    }

    /**
     * @param topic            topic
     * @param groupId          消费组
     * @param partitionCount   分区数
     * @param consumerCount    消费者数
     * @param firstPartitions  成员 1
     * @param secondPartitions 成员 2
     * @param thirdPartitions  成员 3
     * @param exactlyOneIdle   是否恰好一个空闲
     * @param whatItShows      这个案例在演示什么
     * @param pitfall          容易错在哪里
     */
    public record IdleResult(String topic,
                             String groupId,
                             int partitionCount,
                             int consumerCount,
                             List<Integer> firstPartitions,
                             List<Integer> secondPartitions,
                             List<Integer> thirdPartitions,
                             boolean exactlyOneIdle,
                             String whatItShows,
                             String pitfall) {
    }

    /**
     * @param topic            topic
     * @param groupId          消费组
     * @param before           只有一个成员时的分区
     * @param afterFirst       第二个成员加入后，原成员剩下的分区
     * @param afterSecond      新成员分到的分区
     * @param disjoint         两边是否没有交集
     * @param coversAll        两边合起来是否仍是全部分区
     * @param observed         是否观察到了分配变化
     * @param whatItShows      这个案例在演示什么
     * @param pitfall          容易错在哪里
     */
    public record RebalanceResult(String topic,
                                  String groupId,
                                  List<Integer> before,
                                  List<Integer> afterFirst,
                                  List<Integer> afterSecond,
                                  boolean disjoint,
                                  boolean coversAll,
                                  boolean observed,
                                  String whatItShows,
                                  String pitfall) {
    }
}
