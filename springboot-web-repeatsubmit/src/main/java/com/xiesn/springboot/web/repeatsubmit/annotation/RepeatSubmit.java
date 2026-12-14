package com.xiesn.springboot.web.repeatsubmit.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.concurrent.TimeUnit;

/**
 * 短时间防重复提交。同一用户、同一方法、同一路径在间隔内再次进入会被拒绝。
 * <p>不看请求体。请求体才是业务身份时，用 {@link Idempotent}。</p>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RepeatSubmit {

    /**
     * 间隔长度。
     *
     * @return 正数
     */
    long interval() default 2;

    /**
     * 间隔单位。
     *
     * @return 时间单位
     */
    TimeUnit unit() default TimeUnit.SECONDS;
}
