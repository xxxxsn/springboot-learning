package com.xiesn.springboot.mq.rocketmq.lab;

import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.remoting.protocol.heartbeat.MessageModel;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 广播和集群的对照。
 * <p>注解监听器一个进程里只有一个实例，看不出「两组消费者怎么分消息」。
 * 这里每次调用临时拉起两个 DefaultMQPushConsumer，发完就关掉。
 * 关键行为：集群模式下同一条消息只进入组内一个消费者；广播模式下组内每个消费者都收到全量。
 * 容易错：广播消费者的位点在本地。新实例从 CONSUME_FROM_LAST_OFFSET 启动时，
 * 启动前已经发出的消息它看不到。所以必须先 start，再等订阅完成，再发送。
 * 集群重平衡也要几秒，发送太早会全部堆在先注册的那个消费者上，看起来像没负载均衡。</p>
 */
@Component
public class ConsumeModelLab {

    private static final Logger log = LoggerFactory.getLogger(ConsumeModelLab.class);
    private static final int MESSAGE_COUNT = 8;

    private final RocketMQTemplate rocketMQTemplate;
    private final String nameServer;

    public ConsumeModelLab(RocketMQTemplate rocketMQTemplate,
                           @Value("${rocketmq.name-server}") String nameServer) {
        this.rocketMQTemplate = rocketMQTemplate;
        this.nameServer = nameServer;
    }

    /**
     * 跑一轮集群和一轮广播。token 会写进临时 Topic，避免和注解监听器抢消息。
     *
     * @param token 调用方标记，可空
     * @return 两个模式的到达计数
     */
    public Map<String, Object> compare(String token) throws Exception {
        String mark = (token == null || token.isBlank()) ? UUID.randomUUID().toString().substring(0, 8) : token.trim();
        String safe = mark.replaceAll("[^A-Za-z0-9_-]", "");
        if (safe.isEmpty()) {
            safe = "t";
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("token", mark);
        data.put("clustering", run(MessageModel.CLUSTERING, "rmq124-cluster-" + safe, "rmq124-c-" + safe, mark));
        data.put("broadcasting", run(MessageModel.BROADCASTING, "rmq124-broadcast-" + safe, "rmq124-b-" + safe, mark));
        return data;
    }

    private Map<String, Object> run(MessageModel model, String topic, String group, String mark) throws Exception {
        Set<String> left = ConcurrentHashMap.newKeySet();
        Set<String> right = ConcurrentHashMap.newKeySet();
        createTopic(topic);
        DefaultMQPushConsumer consumerA = consumer(model, topic, group, "A", left);
        DefaultMQPushConsumer consumerB = consumer(model, topic, group, "B", right);
        consumerA.start();
        consumerB.start();
        try {
            // 集群要等重平衡把队列分开，否则会在重平衡前把消息都分给先注册的实例，或者两边都没订上。
            // 广播没有重平衡，但订阅完成前发出的消息，LAST_OFFSET 的新实例看不到。
            Thread.sleep(model == MessageModel.CLUSTERING ? 8000 : 3000);
            for (int i = 0; i < MESSAGE_COUNT; i++) {
                rocketMQTemplate.syncSend(topic, mark + "|" + i);
            }
            long deadline = System.currentTimeMillis() + 20000;
            while (System.currentTimeMillis() < deadline && !settled(model, left, right)) {
                Thread.sleep(200);
            }
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("model", model.name());
            view.put("topic", topic);
            view.put("group", group);
            view.put("sent", MESSAGE_COUNT);
            view.put("consumerA", left.size());
            view.put("consumerB", right.size());
            view.put("overlap", intersection(left, right).size());
            Set<String> union = new LinkedHashSet<>();
            union.addAll(left);
            union.addAll(right);
            view.put("covered", union.size());
            log.info("[rocketmq] 消费模式对照 {}", view);
            return view;
        } finally {
            consumerA.shutdown();
            consumerB.shutdown();
        }
    }

    /**
     * 先建 Topic 再启动消费者。Topic 不存在时，新消费者拿不到路由，发出去的消息会落在订阅完成之前。
     */
    private void createTopic(String topic) {
        try {
            rocketMQTemplate.getProducer().createTopic("TBW102", topic, 4, null);
        } catch (Exception ex) {
            log.info("[rocketmq] 创建对照 Topic 时返回 {}，若已存在可忽略", ex.getMessage());
        }
    }

    private DefaultMQPushConsumer consumer(MessageModel model, String topic, String group,
                                           String side, Set<String> sink) throws Exception {
        DefaultMQPushConsumer consumer = new DefaultMQPushConsumer(group);
        consumer.setNamesrvAddr(nameServer);
        consumer.setMessageModel(model);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_LAST_OFFSET);
        consumer.setVipChannelEnabled(false);
        // 同一 JVM 里两个消费者要不同 instanceName，否则客户端实例互相覆盖。
        consumer.setInstanceName(group + "-" + side + "-" + UUID.randomUUID());
        consumer.subscribe(topic, "*");
        consumer.registerMessageListener((MessageListenerConcurrently) (msgs, context) -> {
            msgs.forEach(message -> sink.add(new String(message.getBody(), StandardCharsets.UTF_8)));
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        return consumer;
    }

    private static boolean settled(MessageModel model, Set<String> left, Set<String> right) {
        if (model == MessageModel.BROADCASTING) {
            return left.size() >= MESSAGE_COUNT && right.size() >= MESSAGE_COUNT;
        }
        Set<String> union = new LinkedHashSet<>();
        union.addAll(left);
        union.addAll(right);
        return union.size() >= MESSAGE_COUNT && intersection(left, right).isEmpty();
    }

    private static Set<String> intersection(Set<String> left, Set<String> right) {
        Set<String> both = new LinkedHashSet<>(left);
        both.retainAll(right);
        return both;
    }
}
