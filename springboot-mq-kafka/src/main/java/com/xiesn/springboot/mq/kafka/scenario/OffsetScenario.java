package com.xiesn.springboot.mq.kafka.scenario;

import com.xiesn.springboot.mq.kafka.support.KafkaSupport;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.clients.consumer.CommitFailedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * offset 案例：手动提交、只提交一部分、自动提交会跑在处理前面、poll 间隔过长导致提交失败。
 * <p>
 * 提交给 broker 的数字是「下一条要读的 offset」，不是刚处理完的那条。
 * 处理到 offset=0 时，要提交的是 1。少加这一，重启会把最后一条再读一次；多加会跳过一条。
 * </p>
 * <p>
 * {@code poll()} 返回时，消费者内存里的 position 已经移过这批记录。
 * 自动提交提交的是这个 position，不是「业务已经处理成功」的位置。
 * 官方说明：自动提交要在下次 {@code poll} 或 {@code close()} 之前把这批处理完，
 * 否则提交点会超前，记录就丢了。手动提交把这个时机交给业务。
 * </p>
 */
@Service
public class OffsetScenario {

    private static final Logger log = LoggerFactory.getLogger(OffsetScenario.class);

    private static final Duration WAIT = Duration.ofSeconds(20);

    private final String bootstrapServers;

    /**
     * @param bootstrapServers {@code spring.kafka.bootstrap-servers}
     */
    public OffsetScenario(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        this.bootstrapServers = bootstrapServers;
    }

    /**
     * 处理失败且没有 commit：关掉消费者后，同一组的新消费者从已提交点（这里是「从未提交」）重读。
     * <p>没有提交过时走 {@code auto.offset.reset=earliest}。如果改成 latest，失败后的新消费者会从末尾开始，旧消息直接没了。</p>
     *
     * @return 第一次读到的和处理失败后重读到的 value
     */
    public RedeliveryResult processingFailureRedelivers() {
        String topic = KafkaSupport.newTopicName("off-redeliver");
        List<String> produced = List.of("m0", "m1", "m2");
        produce(topic, produced);
        String groupId = KafkaSupport.newGroupId("redeliver");
        List<String> firstRead = readWithoutCommit(topic, groupId, produced.size());
        List<String> secondRead = readWithoutCommit(topic, groupId, produced.size());
        RedeliveryResult result = new RedeliveryResult(
                topic,
                groupId,
                firstRead,
                secondRead,
                produced.equals(secondRead),
                "enable.auto.commit=false 且中途没调用 commitSync 就 close，组内提交点不动，下一次从最早的未提交位置再读。这是至少一次。",
                "close() 本身不会为手动提交的消费者补一次提交。别把「进程正常退出」理解成 offset 已经安全。"
        );
        log.info("处理失败重投 topic={} group={} replayed={}", topic, groupId, result.replayed());
        return result;
    }

    /**
     * 三条都读到了，但只提交第一条的下一条 offset。新消费者从第二条接着读。
     *
     * @return 重读到的 value，应当是 m1、m2
     */
    public PartialCommitResult resumeFromCommittedOffset() {
        String topic = KafkaSupport.newTopicName("off-partial");
        List<String> produced = List.of("m0", "m1", "m2");
        produce(topic, produced);
        String groupId = KafkaSupport.newGroupId("partial");
        long committedOffset;
        try (KafkaConsumer<String, String> consumer = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of())) {
            consumer.subscribe(List.of(topic));
            List<ConsumerRecord<String, String>> records = KafkaSupport.pollUntilCount(consumer, produced.size(), WAIT);
            if (records.size() < produced.size()) {
                throw new IllegalStateException("部分提交案例没有读全，实际 " + KafkaSupport.values(records));
            }
            ConsumerRecord<String, String> first = records.get(0);
            committedOffset = first.offset() + 1;
            TopicPartition partition = new TopicPartition(first.topic(), first.partition());
            consumer.commitSync(Map.of(partition, new OffsetAndMetadata(committedOffset)));
        }
        List<String> resumed;
        try (KafkaConsumer<String, String> consumer = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of())) {
            consumer.subscribe(List.of(topic));
            resumed = KafkaSupport.values(KafkaSupport.pollUntilCount(consumer, 2, WAIT));
        }
        PartialCommitResult result = new PartialCommitResult(
                topic,
                groupId,
                committedOffset,
                resumed,
                List.of("m1", "m2").equals(resumed),
                "提交点是分区维度的。只把分区 0 的提交点放到第一条之后，重启就从第二条开始，第一条不会再出现。",
                "一批里有多个分区时，必须按分区取本批最大 offset 再加 1。对同一分区先提交大 offset 再提交小 offset，小的不会把提交点拉回去。"
        );
        log.info("部分提交 topic={} committedOffset={} resumed={}", topic, committedOffset, resumed);
        return result;
    }

    /**
     * 处理完并 commitSync 之后，同一组只会看到之后新写入的消息。
     *
     * @return 提交后的空窗，以及新消息
     */
    public SkipResult commitSkipsProcessed() {
        String topic = KafkaSupport.newTopicName("off-skip");
        produce(topic, List.of("old-0", "old-1"));
        String groupId = KafkaSupport.newGroupId("skip");
        try (KafkaConsumer<String, String> consumer = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of())) {
            consumer.subscribe(List.of(topic));
            List<ConsumerRecord<String, String>> records = KafkaSupport.pollUntilCount(consumer, 2, WAIT);
            if (records.size() < 2) {
                throw new IllegalStateException("提交跳过案例没有读全");
            }
            consumer.commitSync();
        }
        try (KafkaConsumer<String, String> consumer = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of())) {
            consumer.subscribe(List.of(topic));
            List<String> quiet = KafkaSupport.values(KafkaSupport.pollDuring(consumer, Duration.ofSeconds(2)));
            try (KafkaProducer<String, String> producer = KafkaSupport.openProducer(bootstrapServers, Map.of())) {
                KafkaSupport.send(producer, topic, 0, "k", "new-only");
            }
            List<String> afterNew = KafkaSupport.values(KafkaSupport.pollUntilCount(consumer, 1, WAIT));
            SkipResult result = new SkipResult(
                    topic,
                    groupId,
                    quiet,
                    afterNew,
                    quiet.isEmpty() && List.of("new-only").equals(afterNew),
                    "commitSync() 不带参数时，提交的是当前 position，也就是这批最后一条的 offset + 1。同一组之后只会看到新消息。",
                    "提交成功只说明位移往前了，不说明业务副作用只发生了一次。数据库没写成功但 offset 已提交，这条消息不会再来。"
            );
            log.info("提交后跳过 topic={} quiet={} afterNew={}", topic, quiet, afterNew);
            return result;
        }
    }

    /**
     * 自动提交 + 正常 close：即使业务标记处理失败，提交点也已经越过这批记录。
     * <p>
     * 条件：{@code enable.auto.commit=true}，并且 {@code close()} 使用默认超时。
     * 客户端文档写明这时会把当前 position 提交掉。position 在 {@code poll} 返回时就已经往后移了，
     * 不看业务有没有成功。
     * </p>
     *
     * @return 处理失败标记，以及新消费者还能不能看见这批消息
     */
    public AutoCommitResult autoCommitRunsAheadOfProcessing() {
        String topic = KafkaSupport.newTopicName("off-auto");
        List<String> produced = List.of("auto-0", "auto-1");
        produce(topic, produced);
        String groupId = KafkaSupport.newGroupId("auto");
        Map<String, Object> autoCommit = Map.of(
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, true,
                // 拉得很长，避免后台周期提交干扰，把「close 时提交」这一下单独露出来。
                ConsumerConfig.AUTO_COMMIT_INTERVAL_MS_CONFIG, 600_000
        );
        try (KafkaConsumer<String, String> consumer = KafkaSupport.openConsumer(bootstrapServers, groupId, autoCommit)) {
            consumer.subscribe(List.of(topic));
            List<ConsumerRecord<String, String>> records = KafkaSupport.pollUntilCount(consumer, produced.size(), WAIT);
            if (records.size() < produced.size()) {
                throw new IllegalStateException("自动提交案例没有读全");
            }
            // 故意不处理成功，也不调用 commitSync。默认 close() 仍会提交 poll 已经推进的 position。
        }
        List<String> left;
        try (KafkaConsumer<String, String> consumer = KafkaSupport.openConsumer(bootstrapServers, groupId, autoCommit)) {
            consumer.subscribe(List.of(topic));
            left = KafkaSupport.values(KafkaSupport.pollDuring(consumer, Duration.ofSeconds(3)));
        }
        AutoCommitResult result = new AutoCommitResult(
                topic,
                groupId,
                true,
                left,
                left.isEmpty(),
                "自动提交把 poll 推进后的 position 交给 close() 或下一次 poll。业务失败赶在这之前没有机会拦下来。",
                "手动提交失败会重读（至少一次）；自动提交在 close 时成功则会跳过（处理失败也当成功）。两条路的丢失点不同。"
        );
        log.info("自动提交超前 topic={} lost={}", topic, result.lostBecauseCommitRanAhead());
        return result;
    }

    /**
     * 读完不提交，然后停止 poll，直到超过 {@code max.poll.interval.ms}。
     * 心跳线程发现后主动离组，这时再 {@code commitSync} 会抛 {@link CommitFailedException}。
     * 同组另一个一直在 poll 的消费者把分区接过去，从上次成功提交的位置重读。本案例从未提交成功，所以从最早重读。
     * <p>
     * 这是官方文档描述的活锁保护，不依赖把进程杀掉。会话超时那种「崩溃检测」要等 {@code session.timeout.ms}，这里不演示。
     * </p>
     *
     * @return 提交失败的异常类型，以及接手的消费者重读到的消息
     */
    public CommitFailedResult commitFailsAfterPollTimeout() {
        String topic = KafkaSupport.newTopicName("off-commit-fail");
        List<String> produced = List.of("c0", "c1");
        produce(topic, produced);
        String groupId = KafkaSupport.newGroupId("commit-fail");
        Map<String, Object> shortPoll = Map.of(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG, 3_000);
        KafkaConsumer<String, String> stalled = KafkaSupport.openConsumer(bootstrapServers, groupId, shortPoll);
        KafkaConsumer<String, String> takeover = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of());
        ExecutorService pool = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "kafka-takeover");
            thread.setDaemon(true);
            return thread;
        });
        try {
            stalled.subscribe(List.of(topic));
            List<String> stalledRead = KafkaSupport.values(KafkaSupport.pollUntilCount(stalled, produced.size(), WAIT));
            takeover.subscribe(List.of(topic));
            Future<List<String>> replayedFuture = pool.submit(() ->
                    KafkaSupport.values(KafkaSupport.pollUntilCount(takeover, produced.size(), Duration.ofSeconds(25))));
            sleepQuietly(5_000);
            String failureType = null;
            String failureMessage = null;
            try {
                stalled.commitSync(Duration.ofSeconds(10));
            } catch (CommitFailedException ex) {
                failureType = ex.getClass().getSimpleName();
                failureMessage = ex.getMessage();
            }
            List<String> replayed = replayedFuture.get(30, TimeUnit.SECONDS);
            CommitFailedResult result = new CommitFailedResult(
                    topic,
                    groupId,
                    3_000,
                    stalledRead,
                    failureType,
                    failureMessage,
                    replayed,
                    "CommitFailedException".equals(failureType) && produced.equals(replayed),
                    "两次 poll 的间隔超过 max.poll.interval.ms 时，客户端主动离组。离组后的 commitSync 会被拒绝，分区交给仍在 poll 的成员。",
                    "心跳还在不代表成员还活着。处理线程堵住时心跳线程仍会打心跳，但 poll 间隔一到就会被踢掉，这时提交的 offset 不会生效。"
            );
            log.info("提交失败 topic={} failure={} replayed={}", topic, failureType, replayed);
            return result;
        } catch (Exception ex) {
            throw new IllegalStateException("提交失败案例没有跑完", ex);
        } finally {
            KafkaSupport.closeQuietly(stalled);
            pool.shutdown();
            KafkaSupport.closeQuietly(takeover);
        }
    }

    private void produce(String topic, List<String> values) {
        KafkaSupport.createTopic(bootstrapServers, topic, 1);
        try (KafkaProducer<String, String> producer = KafkaSupport.openProducer(bootstrapServers, Map.of())) {
            for (String value : values) {
                KafkaSupport.send(producer, topic, 0, "k", value);
            }
        }
    }

    private List<String> readWithoutCommit(String topic, String groupId, int expected) {
        try (KafkaConsumer<String, String> consumer = KafkaSupport.openConsumer(bootstrapServers, groupId, Map.of())) {
            consumer.subscribe(List.of(topic));
            List<String> values = KafkaSupport.values(KafkaSupport.pollUntilCount(consumer, expected, WAIT));
            if (values.size() < expected) {
                throw new IllegalStateException("未提交重读没有读全，实际 " + values);
            }
            return values;
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待 poll 间隔时被中断", ex);
        }
    }

    /**
     * @param topic       topic
     * @param groupId     消费组
     * @param firstRead   第一次读到的消息
     * @param secondRead  不提交直接关闭后，新消费者读到的消息
     * @param replayed    是否整批重读
     * @param whatItShows 这个案例在演示什么
     * @param pitfall     容易错在哪里
     */
    public record RedeliveryResult(String topic,
                                   String groupId,
                                   List<String> firstRead,
                                   List<String> secondRead,
                                   boolean replayed,
                                   String whatItShows,
                                   String pitfall) {
    }

    /**
     * @param topic           topic
     * @param groupId         消费组
     * @param committedOffset 提交上去的「下一条」offset
     * @param resumed         新消费者读到的消息
     * @param resumedFromNext 是否从已提交 offset 接着读
     * @param whatItShows     这个案例在演示什么
     * @param pitfall         容易错在哪里
     */
    public record PartialCommitResult(String topic,
                                      String groupId,
                                      long committedOffset,
                                      List<String> resumed,
                                      boolean resumedFromNext,
                                      String whatItShows,
                                      String pitfall) {
    }

    /**
     * @param topic       topic
     * @param groupId     消费组
     * @param quietWindow 提交之后、新消息写入之前读到的内容，正常应为空
     * @param afterNew    新消息写入后读到的内容
     * @param skipped     旧消息是否被跳过且新消息可见
     * @param whatItShows 这个案例在演示什么
     * @param pitfall     容易错在哪里
     */
    public record SkipResult(String topic,
                             String groupId,
                             List<String> quietWindow,
                             List<String> afterNew,
                             boolean skipped,
                             String whatItShows,
                             String pitfall) {
    }

    /**
     * @param topic                    topic
     * @param groupId                  消费组
     * @param processingMarkedFailed   业务是否标记为处理失败
     * @param visibleAfterClose        close 之后新消费者还能看见的消息
     * @param lostBecauseCommitRanAhead 提交点是否已经超前到把失败的处理也跳过了
     * @param whatItShows              这个案例在演示什么
     * @param pitfall                  容易错在哪里
     */
    public record AutoCommitResult(String topic,
                                   String groupId,
                                   boolean processingMarkedFailed,
                                   List<String> visibleAfterClose,
                                   boolean lostBecauseCommitRanAhead,
                                   String whatItShows,
                                   String pitfall) {
    }

    /**
     * @param topic         topic
     * @param groupId       消费组
     * @param maxPollIntervalMs 停住的那个消费者的 poll 间隔上限
     * @param stalledRead   被踢之前读到但没提交的消息
     * @param failureType   异常类名；提交被拒绝时是 CommitFailedException
     * @param failureMessage 异常说明
     * @param replayed      接手消费者重读到的消息
     * @param observed      提交失败和重读是否都发生了
     * @param whatItShows   这个案例在演示什么
     * @param pitfall       容易错在哪里
     */
    public record CommitFailedResult(String topic,
                                     String groupId,
                                     int maxPollIntervalMs,
                                     List<String> stalledRead,
                                     String failureType,
                                     String failureMessage,
                                     List<String> replayed,
                                     boolean observed,
                                     String whatItShows,
                                     String pitfall) {
    }
}
