package com.xiesn.springboot.redis.ratelimit;

import com.jayway.jsonpath.JsonPath;
import com.xiesn.springboot.redis.ratelimit.annotation.RateLimitAlgorithm;
import com.xiesn.springboot.redis.ratelimit.annotation.RateLimitDimension;
import com.xiesn.springboot.redis.ratelimit.model.RateLimitRule;
import com.xiesn.springboot.redis.ratelimit.service.RateLimitService;
import com.xiesn.springboot.redis.ratelimit.support.RateLimitHeaders;
import com.xiesn.springboot.redis.ratelimit.support.RateLimitKeys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.DataType;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 连真实 Redis 核对三种算法、额度头，以及并发下不会打穿限额。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(RedisRateLimitIntegrationTest.ClockConfig.class)
class RedisRateLimitIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private RateLimitService rateLimitService;

    @Autowired
    private MutableClock clock;

    /**
     * 测试配置：可拨动的时钟。
     */
    @TestConfiguration
    static class ClockConfig {

        /**
         * 提供测试时钟。
         *
         * @return 时钟
         */
        @Bean
        MutableClock rateLimitClock() {
            return new MutableClock();
        }
    }

    /**
     * 把 Spring 指到测试自己拉起的 Redis。
     *
     * @param registry 属性注册表
     */
    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        int port = RedisTestServer.port();
        registry.add("spring.data.redis.host", () -> "127.0.0.1");
        registry.add("spring.data.redis.port", () -> port);
    }

    /**
     * 总览带端口和三种算法名。
     */
    @Test
    void overview_shouldDescribeAlgorithms() throws Exception {
        mockMvc.perform(get("/api/ratelimit/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.port").value(8097))
                .andExpect(jsonPath("$.data.failClosed").value(true))
                .andExpect(jsonPath("$.data.algorithms[0]").value("FIXED_WINDOW"))
                .andExpect(jsonPath("$.data.algorithms[1]").value("SLIDING_WINDOW"))
                .andExpect(jsonPath("$.data.algorithms[2]").value("TOKEN_BUCKET"));
    }

    /**
     * 固定窗口：第三次放行后第四次 429，业务计数不再增加；删掉 Redis key 后重新计数。
     */
    @Test
    void fixedWindow_shouldRejectThenResetWhenKeyRemoved() throws Exception {
        String user = "fixed-reset";
        int before = stat("fixed");
        performFixed(user).andExpect(status().isOk())
                .andExpect(header().string(RateLimitHeaders.REMAINING, "2"))
                .andExpect(header().string(RateLimitHeaders.ALGORITHM, "FIXED_WINDOW"));
        performFixed(user).andExpect(status().isOk());
        performFixed(user).andExpect(status().isOk())
                .andExpect(header().string(RateLimitHeaders.REMAINING, "0"));
        performFixed(user).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value(429))
                .andExpect(jsonPath("$.message").value("请求过于频繁，请稍后再试"))
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
        assertEquals(before + 3, stat("fixed"));

        String key = rateLimitService.key(RateLimitAlgorithm.FIXED_WINDOW, "GET", "/api/ratelimit/fixed",
                RateLimitKeys.headerIdentity(RateLimitHeaders.USER, user));
        assertEquals(DataType.STRING, redis.type(key));
        // 拒绝的那次也会 INCR，计数比放行次数多 1，但 TTL 仍从第一笔算起
        assertEquals("4", redis.opsForValue().get(key));
        Long ttl = redis.getExpire(key, TimeUnit.MILLISECONDS);
        assertTrue(ttl != null && ttl > 0L);
        assertTrue(Boolean.TRUE.equals(redis.delete(key)));

        performFixed(user).andExpect(status().isOk())
                .andExpect(header().string(RateLimitHeaders.REMAINING, "2"));
    }

    /**
     * 换一个用户头不共享固定窗口；查询串也不拆出新额度。
     */
    @Test
    void fixedWindow_shouldIsolateUserAndIgnoreQuery() throws Exception {
        String user = "fixed-query";
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(get("/api/ratelimit/fixed").param("t", Integer.toString(i))
                            .header(RateLimitHeaders.USER, user))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(get("/api/ratelimit/fixed").param("t", "other").header(RateLimitHeaders.USER, user))
                .andExpect(status().isTooManyRequests());
        performFixed("fixed-other-user").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user").value("fixed-other-user"));
    }

    /**
     * 不带头时归到 anonymous，第四次仍被拒绝。
     */
    @Test
    void fixedWindow_shouldLimitAnonymousTogether() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(get("/api/ratelimit/fixed")).andExpect(status().isOk());
        }
        mockMvc.perform(get("/api/ratelimit/fixed"))
                .andExpect(status().isTooManyRequests());
    }

    /**
     * 按 IP 限流时，更换用户头不能多拿额度。
     */
    @Test
    void ipWindow_shouldIgnoreUserHeader() throws Exception {
        int before = stat("ip");
        mockMvc.perform(get("/api/ratelimit/by-ip").header(RateLimitHeaders.USER, "ip-a"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/ratelimit/by-ip").header(RateLimitHeaders.USER, "ip-b"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/ratelimit/by-ip").header(RateLimitHeaders.USER, "ip-c"))
                .andExpect(status().isTooManyRequests());
        assertEquals(before + 2, stat("ip"));
    }

    /**
     * 滑动窗口记的是 ZSET。拨过窗口后旧请求失效，可以再进一次。
     */
    @Test
    void slidingWindow_shouldExpireByClock() throws Exception {
        String user = "slide-1";
        for (int i = 0; i < 3; i++) {
            performSliding(user).andExpect(status().isOk());
        }
        performSliding(user).andExpect(status().isTooManyRequests())
                .andExpect(header().string(RateLimitHeaders.ALGORITHM, "SLIDING_WINDOW"));
        String key = rateLimitService.key(RateLimitAlgorithm.SLIDING_WINDOW, "GET", "/api/ratelimit/sliding",
                RateLimitKeys.headerIdentity(RateLimitHeaders.USER, user));
        assertEquals(DataType.ZSET, redis.type(key));
        assertEquals(3L, redis.opsForZSet().zCard(key));

        clock.plusMillis(10_001L);
        performSliding(user).andExpect(status().isOk())
                .andExpect(header().string(RateLimitHeaders.REMAINING, "2"));
    }

    /**
     * 令牌桶用 HASH 存余量。时间不动时打满就拒绝；拨过补充间隔后恢复 1 次。
     */
    @Test
    void tokenBucket_shouldRefillWhenClockAdvances() throws Exception {
        String user = "token-1";
        for (int i = 0; i < 3; i++) {
            performToken(user).andExpect(status().isOk());
        }
        performToken(user).andExpect(status().isTooManyRequests())
                .andExpect(header().string(RateLimitHeaders.ALGORITHM, "TOKEN_BUCKET"))
                .andExpect(header().string(RateLimitHeaders.REMAINING, "0"));
        String key = rateLimitService.key(RateLimitAlgorithm.TOKEN_BUCKET, "GET", "/api/ratelimit/token",
                RateLimitKeys.headerIdentity(RateLimitHeaders.USER, user));
        assertEquals(DataType.HASH, redis.type(key));

        clock.plusMillis(4_000L);
        performToken(user).andExpect(status().isOk());
        performToken(user).andExpect(status().isTooManyRequests());
    }

    /**
     * 类注解生效；方法注解把额度从 2 提到 5。
     */
    @Test
    void classAnnotation_shouldBeOverriddenByMethod() throws Exception {
        String user = "typed-1";
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(get("/api/ratelimit/typed").header(RateLimitHeaders.USER, user))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.source").value("type"));
        }
        mockMvc.perform(get("/api/ratelimit/typed").header(RateLimitHeaders.USER, user))
                .andExpect(status().isTooManyRequests());

        String looseUser = "typed-loose";
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(get("/api/ratelimit/typed/loose").header(RateLimitHeaders.USER, looseUser))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.source").value("method"));
        }
        mockMvc.perform(get("/api/ratelimit/typed/loose").header(RateLimitHeaders.USER, looseUser))
                .andExpect(status().isTooManyRequests());
    }

    /**
     * 三种算法在并发下都刚好放行额度次数。
     */
    @Test
    void concurrentAcquire_shouldNotExceedLimit() throws Exception {
        assertAtomic(RateLimitAlgorithm.FIXED_WINDOW, "/concurrent/fixed");
        assertAtomic(RateLimitAlgorithm.SLIDING_WINDOW, "/concurrent/sliding");
        assertAtomic(RateLimitAlgorithm.TOKEN_BUCKET, "/concurrent/token");
    }

    /**
     * 40 个并发申请里只应成功 5 次。
     *
     * @param algorithm 算法
     * @param uri       独立路径，避免和别的用例串 key
     */
    private void assertAtomic(RateLimitAlgorithm algorithm, String uri) throws Exception {
        int limit = 5;
        int tasks = 40;
        RateLimitRule rule = new RateLimitRule(algorithm, limit, 60, TimeUnit.SECONDS,
                RateLimitDimension.HEADER, RateLimitHeaders.USER);
        String identity = RateLimitKeys.headerIdentity(RateLimitHeaders.USER, "burst-" + algorithm.name());
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(tasks);
        AtomicInteger allowed = new AtomicInteger();
        AtomicReference<Throwable> error = new AtomicReference<>();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            for (int i = 0; i < tasks; i++) {
                pool.submit(() -> {
                    try {
                        if (!start.await(5, TimeUnit.SECONDS)) {
                            error.compareAndSet(null, new IllegalStateException("等待起跑超时"));
                            return;
                        }
                        if (rateLimitService.acquire(rule, "GET", uri, identity).allowed()) {
                            allowed.incrementAndGet();
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        error.compareAndSet(null, ex);
                    } catch (RuntimeException ex) {
                        error.compareAndSet(null, ex);
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertTrue(done.await(10, TimeUnit.SECONDS), "并发限流没有在 10 秒内结束");
        } finally {
            pool.shutdownNow();
        }
        assertTrue(error.get() == null, () -> "并发调用失败: " + error.get());
        assertEquals(limit, allowed.get());
    }

    /**
     * 读取某个计数。
     *
     * @param name 计数字段
     * @return 当前值
     */
    private int stat(String name) throws Exception {
        String body = mockMvc.perform(get("/api/ratelimit/stats"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        Number value = JsonPath.read(body, "$.data." + name);
        return value.intValue();
    }

    /**
     * 打固定窗口接口。
     *
     * @param user 用户头
     * @return 结果
     */
    private ResultActions performFixed(String user) throws Exception {
        return mockMvc.perform(get("/api/ratelimit/fixed").header(RateLimitHeaders.USER, user));
    }

    /**
     * 打滑动窗口接口。
     *
     * @param user 用户头
     * @return 结果
     */
    private ResultActions performSliding(String user) throws Exception {
        return mockMvc.perform(get("/api/ratelimit/sliding").header(RateLimitHeaders.USER, user));
    }

    /**
     * 打令牌桶接口。
     *
     * @param user 用户头
     * @return 结果
     */
    private ResultActions performToken(String user) throws Exception {
        return mockMvc.perform(get("/api/ratelimit/token").header(RateLimitHeaders.USER, user));
    }
}
