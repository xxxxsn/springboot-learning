package com.xiesn.springboot.redis.lua;

import com.xiesn.springboot.redis.lua.domain.CasChange;
import com.xiesn.springboot.redis.lua.domain.ConcurrentStockReport;
import com.xiesn.springboot.redis.lua.domain.ScriptOutcome;
import com.xiesn.springboot.redis.lua.domain.StockChange;
import com.xiesn.springboot.redis.lua.domain.TransferChange;
import com.xiesn.springboot.redis.lua.domain.TransferReport;
import com.xiesn.springboot.redis.lua.script.LuaScriptExecutor;
import com.xiesn.springboot.redis.lua.service.ConcurrentLuaService;
import com.xiesn.springboot.redis.lua.service.LuaOperationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 连真实 Redis 核对脚本原子性，以及 SHA 被清掉之后还能退回 EVAL。
 */
@SpringBootTest
@AutoConfigureMockMvc
class RedisLuaIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private LuaOperationService operations;

    @Autowired
    private ConcurrentLuaService concurrent;

    @Autowired
    private LuaScriptExecutor executor;

    /**
     * 测试 Redis 和手动用的 6379 不是同一个进程。
     *
     * @param registry 属性
     */
    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        int port = RedisTestServer.port();
        registry.add("spring.data.redis.host", () -> "127.0.0.1");
        registry.add("spring.data.redis.port", () -> port);
    }

    /**
     * 每个用例只清本模块前缀，避免 SCRIPT FLUSH 之外的状态串到下一个用例。
     */
    @BeforeEach
    void cleanKeys() {
        operations.deleteOwnedKeys();
    }

    /**
     * 总览带端口和前缀。
     */
    @Test
    void overview_shouldExposePort() throws Exception {
        mockMvc.perform(get("/api/redis-lua/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.port").value(8095))
                .andExpect(jsonPath("$.data.keyPrefix").value("learning:lua:{demo}:"));
    }

    /**
     * Lua 并发扣减不超卖，卖完为止。
     */
    @Test
    void atomicDeduct_shouldNotOversell() {
        ConcurrentStockReport report = concurrent.deduct("phone", 12, 10, true);
        assertEquals(10, report.successCount(), report.toString());
        assertEquals(2, report.rejectedCount(), report.toString());
        assertEquals(0, report.finalStock());
        assertFalse(report.oversold());
    }

    /**
     * GET 和 SET 对齐之后，8 次成功只让库存从 8 变成 7。
     */
    @Test
    void unsafeDeduct_shouldLoseUpdates() {
        ConcurrentStockReport report = concurrent.deduct("phone", 8, 8, false);
        assertEquals(8, report.successCount(), report.toString());
        assertEquals(7, report.finalStock());
        assertTrue(report.oversold(), report.toString());
    }

    /**
     * 同一旧值只有一个 CAS 能写上。
     */
    @Test
    void compareAndSet_shouldAllowOnlyOneWinner() throws Exception {
        operations.setCas("flag", "v0");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<CasChange>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                // 新值必须和期望值不同。若有人把 v0 写成 v0，值没变，下一个线程仍能匹配成功。
                String updated = "n" + i;
                futures.add(pool.submit(() -> operations.compareAndSet("flag", "v0", updated)));
            }
            int success = 0;
            for (Future<CasChange> future : futures) {
                if (future.get().success()) {
                    success++;
                }
            }
            assertEquals(1, success);
        } finally {
            pool.shutdownNow();
        }
        mockMvc.perform(post("/api/redis-lua/cas/other")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"a\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/redis-lua/cas/other/swap")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expected\":\"b\",\"updated\":\"c\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(9504))
                .andExpect(jsonPath("$.data.current").value("a"));
    }

    /**
     * 并发转账之后两边之和不变，成功笔数等于转出余额能支撑的次数。
     */
    @Test
    void transfer_shouldConserveSum() {
        TransferReport report = concurrent.transfer("alice", "bob", 15, 10, 0, 1);
        assertEquals(10, report.successCount(), report.toString());
        assertEquals(5, report.rejectedCount(), report.toString());
        assertEquals(0, report.fromAfter());
        assertEquals(10, report.toAfter());
        assertTrue(report.sumConserved(), report.toString());
    }

    /**
     * 转入账户不存在时两边都不改，也不能被 INCRBY 自动创建。
     */
    @Test
    void transfer_missingDestination_shouldNotCreateKey() {
        operations.setBalance("alice", 5);
        TransferChange change = operations.transfer("alice", "nobody", 1);
        assertEquals(ScriptOutcome.DEST_MISSING, change.outcome());
        assertEquals(5, change.fromAfter());
        assertNull(change.toAfter());
    }

    /**
     * 库存不足走业务码，响应里仍能看到剩下的数量。
     */
    @Test
    void deductEndpoint_shouldRejectWhenShort() throws Exception {
        operations.setStock("phone", 1);
        mockMvc.perform(post("/api/redis-lua/stocks/phone/deduct")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"qty\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(9501))
                .andExpect(jsonPath("$.data.stockAfter").value(1));
    }

    /**
     * SCRIPT FLUSH 之后下一次扣减要退回 EVAL，并且业务仍然成功。随后重新加载，避免影响别的用例对 SHA 的假设。
     */
    @Test
    void flush_shouldFallBackToEval() {
        operations.setStock("phone", 3);
        int before = executor.fallbackCount();
        executor.flushServerScripts();
        StockChange change = operations.atomicDeduct("phone", 1);
        assertTrue(change.success());
        assertTrue(change.fellBackToEval(), change.toString());
        assertEquals("EVAL", change.execution());
        assertEquals(2, change.stockAfter());
        assertTrue(executor.fallbackCount() > before);
    }
}
