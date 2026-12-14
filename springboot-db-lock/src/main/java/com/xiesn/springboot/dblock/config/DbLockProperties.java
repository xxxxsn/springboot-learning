package com.xiesn.springboot.dblock.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 本模块只暴露两个和「窗口有多长」有关的参数。
 * <p>停顿和等待时间会改变能不能观察到竞态、死锁会不会被事务超时提前掐断，
 * 所以留给配置；扣减 SQL 本身不做成可切换策略，避免把教学路径配没了。</p>
 */
@ConfigurationProperties(prefix = "demo.db-lock")
public class DbLockProperties {

    /**
     * 单次不安全扣减在读和写之间停顿的毫秒数。0 表示不停。
     * 并发接口会改用屏障把线程对齐，不走这个停顿。
     */
    private int unsafePauseMillis = 200;

    /**
     * 死锁演示中，本线程锁住第一行后等待对端的毫秒数。
     */
    private int deadlockPeerWaitMillis = 4000;

    /**
     * @return 不安全扣减的读写停顿
     */
    public int getUnsafePauseMillis() {
        return unsafePauseMillis;
    }

    /**
     * @param unsafePauseMillis 停顿毫秒，负数按 0 处理
     */
    public void setUnsafePauseMillis(int unsafePauseMillis) {
        this.unsafePauseMillis = Math.max(unsafePauseMillis, 0);
    }

    /**
     * @return 等待对端持锁的最长时间
     */
    public int getDeadlockPeerWaitMillis() {
        return deadlockPeerWaitMillis;
    }

    /**
     * @param deadlockPeerWaitMillis 等待毫秒，至少 100，避免配置成 0 时两边都以为对端没来
     */
    public void setDeadlockPeerWaitMillis(int deadlockPeerWaitMillis) {
        this.deadlockPeerWaitMillis = Math.max(deadlockPeerWaitMillis, 100);
    }
}
