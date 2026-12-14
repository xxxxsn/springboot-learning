package com.xiesn.springboot.mq.rocketmq.consumer;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.support.DeliveryLog;
import com.xiesn.springboot.mq.rocketmq.support.RecordingListener;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.annotation.SelectorType;
import org.springframework.stereotype.Component;

/**
 * SQL92 过滤：只收用户属性 {@code amount > 100}。
 * <p>演示：属性来自 Spring Message 里不属于系统字段的 header，客户端会放进 user property。
 * 关键行为：Broker 配置 {@code enablePropertyFilter=true} 时，不满足表达式的消息不会进这个组。
 * 本仓库的 broker.conf 打开了这个开关；若 Broker 没开，订阅阶段会失败或过滤不生效，案例不能算通过。
 * 容易错：把金额写在正文 JSON 里却在 SQL 里写 {@code amount > 100}，SQL 只看属性不看正文；
 * 属性值虽然是字符串，数值比较仍按数字解析，但属性名大小写必须和发送时一致。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.SQL,
        consumerGroup = RocketmqTopics.GROUP_SQL_HIGH,
        selectorType = SelectorType.SQL92,
        selectorExpression = "amount > 100"
)
public class SqlHighListener extends RecordingListener {

    public SqlHighListener(DeliveryLog deliveryLog) {
        super(deliveryLog, RocketmqTopics.CASE_SQL_HIGH);
    }
}
