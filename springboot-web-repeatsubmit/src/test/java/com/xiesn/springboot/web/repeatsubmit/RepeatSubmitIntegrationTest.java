package com.xiesn.springboot.web.repeatsubmit;

import com.jayway.jsonpath.JsonPath;
import com.xiesn.springboot.web.repeatsubmit.support.RepeatHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 防重拒绝第二次，幂等键把第一次的结果交还，并且不增加业务计数。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(RepeatSubmitIntegrationTest.ClockConfig.class)
class RepeatSubmitIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MutableClock clock;

    /**
     * 测试用时钟。必须是 {@link TestConfiguration}，避免盖掉启动类。
     */
    @TestConfiguration
    static class ClockConfig {

        /**
         * 提供可拨动的时钟。
         *
         * @return 时钟
         */
        @Bean
        MutableClock repeatClock() {
            return new MutableClock();
        }
    }

    /**
     * 总览写出端口和规则。
     */
    @Test
    void overview_shouldDescribeBothRules() throws Exception {
        mockMvc.perform(get("/api/repeat/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.port").value(8163))
                .andExpect(jsonPath("$.data.rules[0]").exists());
    }

    /**
     * 同一用户 2 秒内第二单 409，计数不加；换路径、换用户不受影响。拨过间隔后可以再下一单。
     */
    @Test
    void repeatSubmit_shouldRejectSameUserUntilIntervalPasses() throws Exception {
        String user = "order-user";
        int before = stat("orders");
        MvcResult first = mockMvc.perform(post("/api/repeat/orders")
                        .header(RepeatHeaders.USER, user)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"book\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sku").value("book"))
                .andReturn();
        String orderNo = JsonPath.read(first.getResponse().getContentAsString(), "$.data.orderNo");
        assertEquals("O-" + (before + 1), orderNo);

        mockMvc.perform(post("/api/repeat/orders")
                        .header(RepeatHeaders.USER, user)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"pen\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.message").value("请勿重复提交"));
        assertEquals(before + 1, stat("orders"));

        mockMvc.perform(post("/api/repeat/comments").header(RepeatHeaders.USER, user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.commentNo").exists());
        mockMvc.perform(post("/api/repeat/orders").header(RepeatHeaders.USER, "order-other"))
                .andExpect(status().isOk());

        clock.plusMillis(2_001L);
        mockMvc.perform(post("/api/repeat/orders").header(RepeatHeaders.USER, user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orderNo").value("O-" + (before + 3)));
    }

    /**
     * 不带头的请求共用 anonymous。
     */
    @Test
    void repeatSubmit_shouldBucketAnonymousTogether() throws Exception {
        mockMvc.perform(post("/api/repeat/orders")).andExpect(status().isOk());
        mockMvc.perform(post("/api/repeat/orders")).andExpect(status().isConflict());
    }

    /**
     * 没有注解的接口每次都执行。
     */
    @Test
    void plain_shouldIncrementEveryTime() throws Exception {
        int before = stat("plain");
        mockMvc.perform(post("/api/repeat/plain")).andExpect(status().isOk());
        mockMvc.perform(post("/api/repeat/plain")).andExpect(status().isOk());
        assertEquals(before + 2, stat("plain"));
    }

    /**
     * 缺键、坏键是 400。同一键第二次交还第一次的金额，计数不加。另一用户用同一键是另一笔。过期后可以再扣。
     */
    @Test
    void idempotent_shouldReplayFirstResultUntilTtl() throws Exception {
        int before = stat("payments");
        mockMvc.perform(post("/api/repeat/payments")
                        .header(RepeatHeaders.USER, "pay-user")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("缺少幂等键 Idempotency-Key"));

        mockMvc.perform(post("/api/repeat/payments")
                        .header(RepeatHeaders.USER, "pay-user")
                        .header(RepeatHeaders.IDEMPOTENCY_KEY, "short")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        assertEquals(before, stat("payments"));

        MvcResult created = mockMvc.perform(post("/api/repeat/payments")
                        .header(RepeatHeaders.USER, "pay-user")
                        .header(RepeatHeaders.IDEMPOTENCY_KEY, "pay-key-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10}"))
                .andExpect(status().isOk())
                .andExpect(header().string(RepeatHeaders.REPLAYED, "false"))
                .andExpect(jsonPath("$.data.amount").value(10))
                .andReturn();
        String paymentId = JsonPath.read(created.getResponse().getContentAsString(), "$.data.paymentId");

        mockMvc.perform(post("/api/repeat/payments")
                        .header(RepeatHeaders.USER, "pay-user")
                        .header(RepeatHeaders.IDEMPOTENCY_KEY, "pay-key-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":99}"))
                .andExpect(status().isOk())
                .andExpect(header().string(RepeatHeaders.REPLAYED, "true"))
                .andExpect(jsonPath("$.data.paymentId").value(paymentId))
                .andExpect(jsonPath("$.data.amount").value(10));
        assertEquals(before + 1, stat("payments"));

        mockMvc.perform(post("/api/repeat/payments")
                        .header(RepeatHeaders.USER, "pay-other")
                        .header(RepeatHeaders.IDEMPOTENCY_KEY, "pay-key-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":3}"))
                .andExpect(status().isOk())
                .andExpect(header().string(RepeatHeaders.REPLAYED, "false"))
                .andExpect(jsonPath("$.data.amount").value(3));
        assertEquals(before + 2, stat("payments"));

        clock.plusMillis(60_001L);
        mockMvc.perform(post("/api/repeat/payments")
                        .header(RepeatHeaders.USER, "pay-user")
                        .header(RepeatHeaders.IDEMPOTENCY_KEY, "pay-key-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":8}"))
                .andExpect(status().isOk())
                .andExpect(header().string(RepeatHeaders.REPLAYED, "false"))
                .andExpect(jsonPath("$.data.amount").value(8));
        assertEquals(before + 3, stat("payments"));
    }

    /**
     * 查询串不拆出新的防重位。
     */
    @Test
    void repeatSubmit_shouldIgnoreQueryString() throws Exception {
        String user = "query-user";
        mockMvc.perform(post("/api/repeat/orders").param("t", "1").header(RepeatHeaders.USER, user))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/repeat/orders").param("t", "2").header(RepeatHeaders.USER, user))
                .andExpect(status().isConflict());
    }

    /**
     * 读取统计字段。
     *
     * @param name 字段名
     * @return 当前值
     */
    private int stat(String name) throws Exception {
        String body = mockMvc.perform(get("/api/repeat/stats"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        Number value = JsonPath.read(body, "$.data." + name);
        return value.intValue();
    }
}
