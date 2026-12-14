package com.xiesn.springboot.mq.rocketmq.consumer;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.support.DeliveryLog;
import com.xiesn.springboot.mq.rocketmq.support.RecordingListener;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.annotation.SelectorType;
import org.springframework.stereotype.Component;

/**
 * SQL92 对照：只收 {@code amount <= 100}。
 * <p>和高金额组订阅同一 Topic。180 不应出现在这里，50 不应出现在高金额组。
 * 容易错：两个表达式写在同一个消费组。一个组同时只能挂一条 SQL。分组才是对照的前提。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.SQL,
        consumerGroup = RocketmqTopics.GROUP_SQL_LOW,
        selectorType = SelectorType.SQL92,
        selectorExpression = "amount <= 100"
)
public class SqlLowListener extends RecordingListener {

    public SqlLowListener(DeliveryLog deliveryLog) {
        super(deliveryLog, RocketmqTopics.CASE_SQL_LOW);
    }
}
