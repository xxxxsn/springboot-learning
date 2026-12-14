package com.xiesn.springboot.mq.rabbitmq.advanced.listener;

import com.xiesn.springboot.mq.rabbitmq.advanced.model.ConsumedRecord;
import com.xiesn.springboot.mq.rabbitmq.advanced.model.DemoMessage;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.AdvancedNames;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.MessageLedger;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.Outcomes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * 延迟插件的消费者。容器先不启动，等探测到 x-delayed-message 交换机声明成功后再 start。
 * <p>
 * 插件按每条消息的 x-delay 计时，消息不在普通队列里排队，所以不会被前面一条更长的延迟堵住。
 * 这和 TTL 持有队列的队头阻塞不一样。插件没装时这个监听器保持停止，不影响其它案例。
 */
@Component
public class PluginDelayListener {

    private static final Logger log = LoggerFactory.getLogger(PluginDelayListener.class);

    private final MessageLedger ledger;

    /**
     * @param ledger 账本
     */
    public PluginDelayListener(MessageLedger ledger) {
        this.ledger = ledger;
    }

    /**
     * 到点后插件把消息投进普通队列，这里自动确认。
     *
     * @param message 消息
     */
    @RabbitListener(id = "pluginDelay", queues = AdvancedNames.PLUGIN_QUEUE, autoStartup = "false")
    public void onPlugin(DemoMessage message) {
        ledger.add(new ConsumedRecord(
                message.id(),
                message.bizId(),
                AdvancedNames.PLUGIN_QUEUE,
                Outcomes.PLUGIN,
                false,
                null,
                0,
                message.body(),
                message.sentAt(),
                System.currentTimeMillis()
        ));
        log.info("[rabbitmq-advanced] 插件延迟到达 id={} sentAt={}。x-delay 到期才入队，短延迟不会被长延迟堵住",
                message.id(), message.sentAt());
    }
}
