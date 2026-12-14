package com.xiesn.springboot.redis.ratelimit;

import com.xiesn.springboot.redis.ratelimit.support.RateLimitHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 开关关闭时注解还在，但不再访问额度。
 */
@SpringBootTest(properties = "learning.ratelimit.enabled=false")
@AutoConfigureMockMvc
class RateLimitDisabledTest {

    @Autowired
    private MockMvc mockMvc;

    /**
     * 测试上下文仍连到真实 Redis，避免自动配置去连一个不存在的 6379。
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
     * 超过原来的 3 次仍然 200，并且不写限流头。
     */
    @Test
    void disabled_shouldLetEveryCallThrough() throws Exception {
        for (int i = 0; i < 4; i++) {
            mockMvc.perform(get("/api/ratelimit/fixed").header(RateLimitHeaders.USER, "disabled-1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(header().string(RateLimitHeaders.LIMIT, nullValue()));
        }
        mockMvc.perform(get("/api/ratelimit/stats"))
                .andExpect(jsonPath("$.data.fixed").value(4));
    }
}
