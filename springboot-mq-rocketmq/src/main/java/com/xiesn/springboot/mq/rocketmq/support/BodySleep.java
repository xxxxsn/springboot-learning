package com.xiesn.springboot.mq.rocketmq.support;

import org.apache.rocketmq.common.message.MessageExt;

import java.nio.charset.StandardCharsets;

/**
 * 顺序对照用的正文格式：{@code token|序号|休眠毫秒}。
 * <p>休眠放在消费端，是为了让后发出的消息有机会先处理完。
 * 生产业务不要用睡眠制造顺序。</p>
 */
public final class BodySleep {

    private BodySleep() {
    }

    /**
     * 按正文第三段休眠。格式不对就当 0，避免演示消息把监听器打进重试。
     *
     * @param message 当前消息
     */
    public static void sleepIfRequested(MessageExt message) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        String[] parts = body.split("\\|");
        if (parts.length < 3) {
            return;
        }
        int sleepMs;
        try {
            sleepMs = Integer.parseInt(parts[2]);
        } catch (NumberFormatException ex) {
            return;
        }
        if (sleepMs <= 0) {
            return;
        }
        try {
            Thread.sleep(sleepMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
