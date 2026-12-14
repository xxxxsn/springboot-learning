package com.xiesn.springboot.redis.ratelimit;

import com.xiesn.springboot.redis.ratelimit.support.RateLimitHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Redis 端口不通时必须拒绝，不能把请求放进业务方法。
 */
@SpringBootTest(properties = {
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=1",
        "spring.data.redis.timeout=500ms",
        "spring.data.redis.connect-timeout=500ms"
})
@AutoConfigureMockMvc
class RedisDownRateLimitTest {

    @Autowired
    private MockMvc mockMvc;

    /**
     * 限流接口 503，未标注的统计接口仍可看，且固定窗口计数没有增加。
     */
    @Test
    void redisDown_shouldFailClosed() throws Exception {
        mockMvc.perform(get("/api/ratelimit/fixed").header(RateLimitHeaders.USER, "down-1"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(503))
                .andExpect(jsonPath("$.message").value("限流组件不可用"))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(header().string(RateLimitHeaders.ALGORITHM, "FIXED_WINDOW"))
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));

        mockMvc.perform(get("/api/ratelimit/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fixed").value(0));
    }
}
