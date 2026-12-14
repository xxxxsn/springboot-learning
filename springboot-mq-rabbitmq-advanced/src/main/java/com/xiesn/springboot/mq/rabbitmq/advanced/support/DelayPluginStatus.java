package com.xiesn.springboot.mq.rabbitmq.advanced.support;

import org.springframework.stereotype.Component;

/**
 * 启动时探测 rabbitmq_delayed_message_exchange 的结果。
 * 插件不在官方发行包里，版本还必须和 broker 对齐；没装上时延迟案例改走 TTL + 死信。
 */
@Component
public class DelayPluginStatus {

    private volatile boolean enabled;
    private volatile String reason = "尚未探测";

    /**
     * @param reason 给人看的说明
     */
    public void enable(String reason) {
        this.enabled = true;
        this.reason = reason;
    }

    /**
     * @param reason 失败原因，接口会原样返回
     */
    public void disable(String reason) {
        this.enabled = false;
        this.reason = reason;
    }

    /**
     * @return 插件交换机是否声明成功并且监听器已启动
     */
    public boolean enabled() {
        return enabled;
    }

    /**
     * @return 可用或不可用的原因
     */
    public String reason() {
        return reason;
    }
}
