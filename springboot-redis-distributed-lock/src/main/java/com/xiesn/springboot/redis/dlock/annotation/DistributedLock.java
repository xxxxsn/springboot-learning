package com.xiesn.springboot.redis.dlock.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 方法级分布式锁。{@link #key()} 是 SpEL，不是普通字符串拼接。
 * <p>注解属性必须是 Java 常量，所以写成 {@code key = "'sku:' + #skuId"}。
 * {@code #skuId} 依赖编译参数名（父 POM 已打开 {@code -parameters}）。
 * 同一个类里自己调用自己不会经过代理，这把注解不会生效。</p>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface DistributedLock {

    /**
     * SpEL。可用方法参数名，例如 {@code 'order:' + #orderId}。
     *
     * @return 表达式
     */
    String key();

    /**
     * 最多等多久。到点仍被占用就抛业务异常，不会无锁进入方法。
     *
     * @return 毫秒
     */
    long waitMillis() default 3_000;

    /**
     * 租约。看门狗开启时，业务没结束会按这个长度继续续期；关闭时，超过这段时间锁会自己消失。
     *
     * @return 毫秒
     */
    long leaseMillis() default 10_000;

    /**
     * 是否在持有期间续期。关闭它才能观察到「业务还在跑，锁已经没了」。
     *
     * @return 开启看门狗
     */
    boolean watchdog() default true;
}
