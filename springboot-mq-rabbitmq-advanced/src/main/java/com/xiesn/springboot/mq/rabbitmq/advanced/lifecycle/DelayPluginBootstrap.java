package com.xiesn.springboot.mq.rabbitmq.advanced.lifecycle;

import com.xiesn.springboot.mq.rabbitmq.advanced.support.AdvancedNames;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.DelayPluginStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.MessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 启动后再声明延迟插件交换机。
 * <p>
 * 如果写成 @Bean，插件没装时 broker 会以 unknown exchange type 关掉 channel，整个应用起不来。
 * 声明失败就保持插件监听器停止，TTL + 死信的延迟案例仍然可用。
 */
@Component
public class DelayPluginBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DelayPluginBootstrap.class);

    private final RabbitTemplate rabbitTemplate;
    private final RabbitListenerEndpointRegistry registry;
    private final DelayPluginStatus status;

    /**
     * @param rabbitTemplate 用来在单独 channel 上声明交换机
     * @param registry       按监听器 id 启动插件消费者
     * @param status         把探测结果留给接口和测试
     */
    public DelayPluginBootstrap(RabbitTemplate rabbitTemplate,
                                RabbitListenerEndpointRegistry registry,
                                DelayPluginStatus status) {
        this.rabbitTemplate = rabbitTemplate;
        this.registry = registry;
        this.status = status;
    }

    /**
     * 声明 x-delayed-message，绑上插件队列，再启动 id=pluginDelay 的容器。
     *
     * @param args 启动参数，这里不用
     */
    @Override
    public void run(ApplicationArguments args) {
        try {
            rabbitTemplate.execute(channel -> {
                channel.exchangeDeclare(AdvancedNames.DELAYED_EXCHANGE, "x-delayed-message", true, false,
                        Map.of("x-delayed-type", "direct"));
                channel.queueDeclare(AdvancedNames.PLUGIN_QUEUE, true, false, false,
                        Map.of("x-queue-type", "classic"));
                channel.queueBind(AdvancedNames.PLUGIN_QUEUE, AdvancedNames.DELAYED_EXCHANGE, AdvancedNames.RK_PLUGIN);
                return null;
            });
            MessageListenerContainer container = registry.getListenerContainer("pluginDelay");
            if (container == null) {
                status.disable("找不到 id=pluginDelay 的监听容器");
                log.warn("[rabbitmq-advanced] {}", status.reason());
                return;
            }
            if (!container.isRunning()) {
                container.start();
            }
            status.enable("rabbitmq_delayed_message_exchange 可用，x-delay 按单条消息计时");
            log.info("[rabbitmq-advanced] {}", status.reason());
        } catch (RuntimeException ex) {
            status.disable(ex.getMessage());
            log.warn("[rabbitmq-advanced] 延迟插件不可用，/delay/plugin 不会投递。请改用 /delay/ttl。原因：{}", ex.getMessage());
        }
    }
}
