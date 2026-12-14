package com.xiesn.springboot.mq.rocketmq.tx;

import org.apache.rocketmq.spring.annotation.RocketMQTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * RocketMQ 事务消息的本地事务回调。
 * <p>演示三种返回：COMMIT 立即对消费者可见，ROLLBACK 丢弃半消息，UNKNOWN 先不可见，等 Broker 回查。
 * 关键行为：executeLocalTransaction 在发送线程里执行；checkLocalTransaction 在事务回查线程里执行，
 * 可能换一台生产者实例，所以回查状态不能只放在方法参数里。这里用进程内 Map 模拟「本地事务结果」。
 * 容易错：Map 重启即失，回查会不知道该提交还是回滚。生产环境要查数据库。
 * 回查由 Broker 发起，间隔是 broker.conf 的 transactionCheckInterval，不是监听器能改的。
 * 本监听器不写业务库，和 #123 本地消息表的边界就在这里：那里解决的是「数据库和消息表同事务」，
 * 这里只解决「RocketMQ 半消息何时对消费者可见」。</p>
 */
@RocketMQTransactionListener
public class OrderTransactionListener implements RocketMQLocalTransactionListener {

    private static final Logger log = LoggerFactory.getLogger(OrderTransactionListener.class);

    /** 业务键 → 回查时应给出的结论。只在 UNKNOWN 分支写入。 */
    private final Map<String, RocketMQLocalTransactionState> checks = new ConcurrentHashMap<>();

    /**
     * 发送半消息成功后立刻调用。arg 是 sendMessageInTransaction 的第三个参数。
     * COMMIT / ROLLBACK 当场结束；UNKNOWN 把「最终提交」记下来，留给回查。
     */
    @Override
    public RocketMQLocalTransactionState executeLocalTransaction(Message message, Object arg) {
        String decision = arg == null ? "COMMIT" : arg.toString();
        String key = keyOf(message);
        log.info("[rocketmq] 本地事务执行 key={} decision={}", key, decision);
        if ("ROLLBACK".equals(decision)) {
            return RocketMQLocalTransactionState.ROLLBACK;
        }
        if ("UNKNOWN".equals(decision)) {
            checks.put(key, RocketMQLocalTransactionState.COMMIT);
            return RocketMQLocalTransactionState.UNKNOWN;
        }
        return RocketMQLocalTransactionState.COMMIT;
    }

    /**
     * Broker 迟迟没收到提交或回滚时回查。默认大约 60 秒，本仓库 broker.conf 改成 3 秒只为演示。
     * 查不到记录就继续 UNKNOWN，不要猜一个 COMMIT，否则会把没做完的业务发出去。
     */
    @Override
    public RocketMQLocalTransactionState checkLocalTransaction(Message message) {
        String key = keyOf(message);
        RocketMQLocalTransactionState state = checks.getOrDefault(key, RocketMQLocalTransactionState.UNKNOWN);
        log.info("[rocketmq] 事务回查 key={} state={}", key, state);
        return state;
    }

    private static String keyOf(Message message) {
        Object key = message.getHeaders().get("rocketmq_KEYS");
        if (key == null) {
            key = message.getHeaders().get("KEYS");
        }
        return key == null ? "" : key.toString();
    }
}
