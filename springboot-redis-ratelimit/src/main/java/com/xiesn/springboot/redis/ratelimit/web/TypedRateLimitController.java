package com.xiesn.springboot.redis.ratelimit.web;

import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.redis.ratelimit.annotation.RateLimit;
import com.xiesn.springboot.redis.ratelimit.annotation.RateLimitDimension;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 类上的注解作用到每个方法；方法上再标一次则只覆盖该方法。
 */
@RestController
@RequestMapping("/api/ratelimit/typed")
@RateLimit(limit = 2, window = 60, unit = TimeUnit.SECONDS, dimension = RateLimitDimension.HEADER)
public class TypedRateLimitController {

    /**
     * 继承类上的每分钟 2 次。
     *
     * @return 来源标记
     */
    @GetMapping
    public R<Map<String, String>> inherited() {
        return R.ok(Map.of("source", "type"));
    }

    /**
     * 方法注解把额度放大到 5，用来对照类上的 2 次。
     *
     * @return 来源标记
     */
    @RateLimit(limit = 5, window = 60, unit = TimeUnit.SECONDS, dimension = RateLimitDimension.HEADER)
    @GetMapping("/loose")
    public R<Map<String, String>> loose() {
        return R.ok(Map.of("source", "method"));
    }
}
