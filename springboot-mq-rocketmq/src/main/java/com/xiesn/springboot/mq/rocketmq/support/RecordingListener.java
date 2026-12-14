package com.xiesn.springboot.mq.rocketmq.support;

import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.core.RocketMQListener;

/**
 * 把 MessageExt 记进收件箱的监听器基类。
 * <p>用 MessageExt 而不是 String，是为了能看到 queueId、Tag、reconsumeTimes。
 * 这些字段在重试和顺序对照里是证据，只收正文会把它们丢掉。</p>
 */
public abstract class RecordingListener implements RocketMQListener<MessageExt> {

    private final DeliveryLog deliveryLog;
    private final String caseId;

    /**
     * @param deliveryLog 收件箱
     * @param caseId      本监听器对应的案例名
     */
    protected RecordingListener(DeliveryLog deliveryLog, String caseId) {
        this.deliveryLog = deliveryLog;
        this.caseId = caseId;
    }

    /**
     * 先做案例自己的等待或失败，再记入收件箱。
     * 顺序对照要把休眠放在记录前，收件箱顺序才是处理完成的顺序。
     */
    @Override
    public void onMessage(MessageExt message) {
        beforeAppend(message);
        deliveryLog.append(caseId, message);
    }

    /**
     * 记入收件箱之前的动作。默认什么都不做。
     *
     * @param message 当前消息
     */
    protected void beforeAppend(MessageExt message) {
    }

    protected DeliveryLog deliveryLog() {
        return deliveryLog;
    }
}
