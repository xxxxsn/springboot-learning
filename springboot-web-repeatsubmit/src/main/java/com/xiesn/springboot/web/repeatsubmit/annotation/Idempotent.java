package com.xiesn.springboot.web.repeatsubmit.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.concurrent.TimeUnit;

/**
 * 幂等键。客户端在 {@code Idempotency-Key} 里带上同一笔业务的键。
 * <p>第一次执行并记住返回值；保留时间内的重复请求直接交还那次结果，不再调用业务方法。</p>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Idempotent {

    /**
     * 结果保留多久。
     *
     * @return 正数
     */
    long ttl() default 60;

    /**
     * 保留时间的单位。
     *
     * @return 时间单位
     */
    TimeUnit unit() default TimeUnit.SECONDS;
}
