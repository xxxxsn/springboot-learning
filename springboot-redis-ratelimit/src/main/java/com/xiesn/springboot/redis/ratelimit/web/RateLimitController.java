package com.xiesn.springboot.redis.ratelimit.web;

import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.redis.ratelimit.annotation.RateLimit;
import com.xiesn.springboot.redis.ratelimit.annotation.RateLimitAlgorithm;
import com.xiesn.springboot.redis.ratelimit.annotation.RateLimitDimension;
import com.xiesn.springboot.redis.ratelimit.support.RateLimitHeaders;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 三种算法各一个接口。计数器只在方法真正执行时增加，被拦截的请求不会加。
 */
@RestController
@RequestMapping("/api/ratelimit")
public class RateLimitController {

    private final AtomicInteger fixedAccepted = new AtomicInteger();
    private final AtomicInteger slidingAccepted = new AtomicInteger();
    private final AtomicInteger tokenAccepted = new AtomicInteger();
    private final AtomicInteger ipAccepted = new AtomicInteger();

    /**
     * 说明三种算法和观察方式。
     *
     * @return 说明
     */
    @GetMapping("/overview")
    public R<Map<String, Object>> overview() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("port", 8097);
        data.put("failClosed", true);
        data.put("algorithms", List.of("FIXED_WINDOW", "SLIDING_WINDOW", "TOKEN_BUCKET"));
        data.put("rules", List.of(
                "固定窗口用 INCR，窗口交界可能连续放进两个窗口的额度",
                "滑动窗口按请求时间记 ZSET，只保留窗口内已放行的请求",
                "令牌桶允许一次打满容量，然后按窗口长度匀速补",
                "Redis 不可用时返回 503，不放行",
                "查询串不进 key"
        ));
        return R.ok(data);
    }

    /**
     * 各接口真正执行过的次数。
     *
     * @return 计数
     */
    @GetMapping("/stats")
    public R<Map<String, Integer>> stats() {
        Map<String, Integer> data = new LinkedHashMap<>();
        data.put("fixed", fixedAccepted.get());
        data.put("sliding", slidingAccepted.get());
        data.put("token", tokenAccepted.get());
        data.put("ip", ipAccepted.get());
        return R.ok(data);
    }

    /**
     * 固定窗口：同一 {@code X-User-Id} 每 60 秒 3 次。
     *
     * @param request 当前请求
     * @return 放行序号
     */
    @RateLimit(algorithm = RateLimitAlgorithm.FIXED_WINDOW, limit = 3, window = 60,
            unit = TimeUnit.SECONDS, dimension = RateLimitDimension.HEADER)
    @GetMapping("/fixed")
    public R<Map<String, Object>> fixed(HttpServletRequest request) {
        return accepted("FIXED_WINDOW", fixedAccepted.incrementAndGet(), request);
    }

    /**
     * 滑动窗口：同一用户 10 秒内 3 次。
     *
     * @param request 当前请求
     * @return 放行序号
     */
    @RateLimit(algorithm = RateLimitAlgorithm.SLIDING_WINDOW, limit = 3, window = 10,
            unit = TimeUnit.SECONDS, dimension = RateLimitDimension.HEADER)
    @GetMapping("/sliding")
    public R<Map<String, Object>> sliding(HttpServletRequest request) {
        return accepted("SLIDING_WINDOW", slidingAccepted.incrementAndGet(), request);
    }

    /**
     * 令牌桶：容量 3，约每 10 秒补满。
     *
     * @param request 当前请求
     * @return 放行序号
     */
    @RateLimit(algorithm = RateLimitAlgorithm.TOKEN_BUCKET, limit = 3, window = 10,
            unit = TimeUnit.SECONDS, dimension = RateLimitDimension.HEADER)
    @GetMapping("/token")
    public R<Map<String, Object>> token(HttpServletRequest request) {
        return accepted("TOKEN_BUCKET", tokenAccepted.incrementAndGet(), request);
    }

    /**
     * 按远端地址限流，换用户头不能绕过。
     *
     * @param request 当前请求
     * @return 放行序号
     */
    @RateLimit(algorithm = RateLimitAlgorithm.FIXED_WINDOW, limit = 2, window = 60,
            unit = TimeUnit.SECONDS, dimension = RateLimitDimension.IP)
    @GetMapping("/by-ip")
    public R<Map<String, Object>> byIp(HttpServletRequest request) {
        return accepted("FIXED_WINDOW", ipAccepted.incrementAndGet(), request);
    }

    /**
     * 组装放行响应。
     *
     * @param algorithm 算法名
     * @param accepted  本接口累计放行次数
     * @param request   当前请求
     * @return 统一响应
     */
    private static R<Map<String, Object>> accepted(String algorithm, int accepted, HttpServletRequest request) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("algorithm", algorithm);
        data.put("accepted", accepted);
        String user = request.getHeader(RateLimitHeaders.USER);
        data.put("user", user == null || user.isBlank() ? "anonymous" : user);
        return R.ok(data);
    }
}
