package com.xiesn.springboot.mq.kafka.advanced.scenario;

import com.xiesn.springboot.mq.kafka.advanced.support.KafkaSupport;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 事务生产者的可见性，以及 Spring {@link KafkaTemplate#executeInTransaction} 的提交 / 回滚。
 * <p>
 * {@code isolation.level=read_committed} 只把已经提交的事务记录交给 poll，abort 的记录会被跳过，
 * 还没 commit/abort 的事务会挡住这个消费者往后读（只能读到 LSO 之前）。
 * {@code read_uncommitted} 是默认值，进行中的和已经 abort 的记录都能读到。
 * 非事务消息两种隔离级别都能读到；本案例的消息全部来自事务生产者。
 * </p>
 * <p>
 * 单 broker 必须把 {@code transaction.state.log.replication.factor} 和 min.isr 设为 1。
 * 默认副本因子是 3，事务协调器会一直等 ISR，{@code initTransactions()} 起不来。
 * 配了 {@code transactional.id} 就隐含打开幂等，不必再单独证明一次。
 * </p>
 */
@Service
public class TransactionScenario {

    private static final Logger log = LoggerFactory.getLogger(TransactionScenario.class);

    private final String bootstrapServers;
    private final KafkaTemplate<String, String> kafkaTemplate;

    /**
     * @param bootstrapServers broker 地址
     * @param kafkaTemplate    Boot 按 transaction-id-prefix 配好的事务模板
     */
    public TransactionScenario(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers,
                               KafkaTemplate<String, String> kafkaTemplate) {
        this.bootstrapServers = bootstrapServers;
        this.kafkaTemplate = kafkaTemplate;
    }

    /**
     * 打开的事务、提交的事务、中止的事务，两种隔离级别各读一次。
     *
     * @return 四种读法看到的 value
     */
    public VisibilityResult visibility() {
        String topic = KafkaSupport.newTopicName("tx-vis");
        KafkaSupport.createTopic(bootstrapServers, topic, 1);
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(transactionalProducer("tx-vis"))) {
            producer.initTransactions();
            producer.beginTransaction();
            KafkaSupport.send(producer, topic, 0, "k", "inflight");
            List<String> committedWhileOpen = read(topic, "read_committed", Duration.ofSeconds(3));
            List<String> uncommittedWhileOpen = readUntilSeen(topic, "read_uncommitted", "inflight", Duration.ofSeconds(10));
            producer.abortTransaction();

            producer.beginTransaction();
            KafkaSupport.send(producer, topic, 0, "k", "committed-msg");
            producer.commitTransaction();

            producer.beginTransaction();
            KafkaSupport.send(producer, topic, 0, "k", "aborted-msg");
            producer.abortTransaction();

            List<String> committedFinal = readUntilSeen(topic, "read_committed", "committed-msg", Duration.ofSeconds(10));
            List<String> uncommittedFinal = readUntilSeen(topic, "read_uncommitted", "aborted-msg", Duration.ofSeconds(10));
            VisibilityResult result = new VisibilityResult(
                    topic,
                    committedWhileOpen,
                    uncommittedWhileOpen,
                    committedFinal,
                    uncommittedFinal,
                    !committedWhileOpen.contains("inflight")
                            && uncommittedWhileOpen.contains("inflight")
                            && committedFinal.contains("committed-msg")
                            && !committedFinal.contains("aborted-msg")
                            && !committedFinal.contains("inflight")
                            && uncommittedFinal.contains("committed-msg")
                            && uncommittedFinal.contains("aborted-msg")
                            && uncommittedFinal.contains("inflight"),
                    "commit 之后 read_committed 能看见；abort 之后 read_committed 看不见，read_uncommitted 仍能看见。事务还开着时 read_committed 也看不见。",
                    "read_committed 会停在第一个还没结束的事务前面。有生产者开始事务后崩溃、迟迟不 abort，后面已经提交的消息也会被这种消费者卡住。"
            );
            log.info("事务可见性 topic={} committedFinal={} uncommittedFinal={}",
                    topic, committedFinal, uncommittedFinal);
            return result;
        }
    }

    /**
     * {@code executeInTransaction} 正常返回则提交；回调抛异常则 abort。
     * <p>模板上的事务和原始生产者是同一套协议。这里用它，是为了看到 Spring 把 begin/commit/abort 收进回调之后，隔离级别仍然生效。</p>
     *
     * @return 两种隔离级别读到的 value
     */
    public SpringTemplateResult springTemplate() {
        String topic = KafkaSupport.newTopicName("tx-spring");
        KafkaSupport.createTopic(bootstrapServers, topic, 1);
        kafkaTemplate.executeInTransaction(template -> {
            template.send(topic, 0, "spring", "spring-committed");
            return true;
        });
        RuntimeException aborted = null;
        try {
            kafkaTemplate.executeInTransaction(template -> {
                // 先等到 broker 收下这条记录再抛异常。若 send 还在客户端缓冲区里就 abort，
                // 批次会被直接取消，日志里没有记录，read_uncommitted 也看不到。
                try {
                    template.send(topic, 0, "spring", "spring-aborted").get(10, TimeUnit.SECONDS);
                } catch (Exception ex) {
                    throw new IllegalStateException("事务内发送失败", ex);
                }
                throw new IllegalStateException("模拟业务失败，回滚 Kafka 事务");
            });
        } catch (RuntimeException ex) {
            aborted = ex;
        }
        List<String> committedView = readUntilSeen(topic, "read_committed", "spring-committed", Duration.ofSeconds(10));
        List<String> uncommittedView = readUntilSeen(topic, "read_uncommitted", "spring-aborted", Duration.ofSeconds(10));
        SpringTemplateResult result = new SpringTemplateResult(
                topic,
                aborted == null ? null : aborted.getMessage(),
                committedView,
                uncommittedView,
                aborted != null
                        && committedView.contains("spring-committed")
                        && !committedView.contains("spring-aborted")
                        && uncommittedView.contains("spring-committed")
                        && uncommittedView.contains("spring-aborted"),
                "KafkaTemplate.executeInTransaction：回调正常结束就 commit，抛运行时异常就 abort。可见性和原始生产者一样。",
                "事务模板要求 producer factory 带 transaction-id-prefix。在回调外面直接 template.send，会因为没有事务而抛 IllegalStateException。"
        );
        log.info("Spring 事务模板 topic={} committed={} uncommitted={}", topic, committedView, uncommittedView);
        return result;
    }

    private Map<String, Object> transactionalProducer(String prefix) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        props.put(ProducerConfig.TRANSACTIONAL_ID_CONFIG, prefix + "-" + UUID.randomUUID());
        return props;
    }

    private List<String> read(String topic, String isolation, Duration window) {
        return collect(topic, isolation, window, values -> false);
    }

    private List<String> readUntilSeen(String topic, String isolation, String marker, Duration timeout) {
        return collect(topic, isolation, timeout, values -> values.contains(marker));
    }

    private List<String> collect(String topic,
                                 String isolation,
                                 Duration timeout,
                                 java.util.function.Predicate<List<String>> done) {
        Map<String, Object> overrides = Map.of(ConsumerConfig.ISOLATION_LEVEL_CONFIG, isolation);
        try (KafkaConsumer<String, String> consumer =
                     KafkaSupport.openConsumer(bootstrapServers, KafkaSupport.newGroupId("tx-" + isolation), overrides)) {
            consumer.assign(List.of(new TopicPartition(topic, 0)));
            List<String> values = new ArrayList<>();
            long deadline = System.nanoTime() + timeout.toNanos();
            while (System.nanoTime() < deadline) {
                long remainMs = Duration.ofNanos(deadline - System.nanoTime()).toMillis();
                if (remainMs <= 0) {
                    break;
                }
                consumer.poll(Duration.ofMillis(Math.min(400, remainMs))).forEach(record -> values.add(record.value()));
                if (done.test(values)) {
                    break;
                }
            }
            return values;
        }
    }

    /**
     * @param topic                   topic
     * @param committedWhileOpen      事务未结束时 read_committed 看到的内容
     * @param uncommittedWhileOpen    事务未结束时 read_uncommitted 看到的内容
     * @param committedFinal          提交和中止都完成后，read_committed 看到的内容
     * @param uncommittedFinal        同一时刻 read_uncommitted 看到的内容
     * @param matchesDoc              是否符合隔离级别文档
     * @param whatItShows             这个案例在演示什么
     * @param pitfall                 容易错在哪里
     */
    public record VisibilityResult(String topic,
                                   List<String> committedWhileOpen,
                                   List<String> uncommittedWhileOpen,
                                   List<String> committedFinal,
                                   List<String> uncommittedFinal,
                                   boolean matchesDoc,
                                   String whatItShows,
                                   String pitfall) {
    }

    /**
     * @param topic            topic
     * @param abortMessage     回调抛出的说明
     * @param committedView    read_committed
     * @param uncommittedView  read_uncommitted
     * @param matchesDoc       提交可见、回滚对 read_committed 不可见
     * @param whatItShows      这个案例在演示什么
     * @param pitfall          容易错在哪里
     */
    public record SpringTemplateResult(String topic,
                                       String abortMessage,
                                       List<String> committedView,
                                       List<String> uncommittedView,
                                       boolean matchesDoc,
                                       String whatItShows,
                                       String pitfall) {
    }
}
