package com.xiesn.springboot.dblock;

import com.xiesn.springboot.dblock.domain.ConcurrentDeductReport;
import com.xiesn.springboot.dblock.domain.DeadlockReport;
import com.xiesn.springboot.dblock.domain.DeductMode;
import com.xiesn.springboot.dblock.domain.DeductResult;
import com.xiesn.springboot.dblock.service.ConcurrentDeductService;
import com.xiesn.springboot.dblock.service.DeadlockDemoService;
import com.xiesn.springboot.dblock.service.StockDeductService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 扣库存和死锁的集成测试。并发断言看最终库存和重叠次数，不依赖某一次调度刚好撞上。
 */
@SpringBootTest(properties = "demo.db-lock.unsafe-pause-millis=0")
@AutoConfigureMockMvc
class DbLockIntegrationTest {

    private static final long RACE_SKU = 2L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StockDeductService stockDeductService;

    @Autowired
    private ConcurrentDeductService concurrentDeductService;

    @Autowired
    private DeadlockDemoService deadlockDemoService;

    /**
     * 每个用例从已知库存开始。死锁用的是另一张表，不受这里影响。
     */
    @BeforeEach
    void resetStocks() {
        stockDeductService.reset(1L, 100);
        stockDeductService.reset(RACE_SKU, 10);
    }

    /**
     * 总览带端口和五种写法。
     */
    @Test
    void overview_shouldExposePortAndModes() throws Exception {
        mockMvc.perform(get("/api/db-lock/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.port").value(8068))
                .andExpect(jsonPath("$.data.modes[0]").value("unsafe"))
                .andExpect(jsonPath("$.data.modes[4]").value("pessimistic"));
    }

    /**
     * 单次乐观锁成功时库存减一、版本加一；扣过头返回 6801，响应里仍能看到当前库存。
     */
    @Test
    void singleDeduct_shouldDecreaseOrReject() throws Exception {
        mockMvc.perform(post("/api/db-lock/stocks/1/deduct")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"optimistic\",\"qty\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.stockAfter").value(99))
                .andExpect(jsonPath("$.data.versionAfter").value(1));

        mockMvc.perform(post("/api/db-lock/stocks/1/deduct")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"pessimistic\",\"qty\":1000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(6801))
                .andExpect(jsonPath("$.data.outcome").value("INSUFFICIENT"))
                .andExpect(jsonPath("$.data.stockAfter").value(99));
    }

    /**
     * 不存在的商品走业务码，而不是 500。
     */
    @Test
    void missingSku_shouldReturnNotFoundCode() throws Exception {
        mockMvc.perform(get("/api/db-lock/stocks/999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(6804));
    }

    /**
     * 读完对齐后再写绝对值：8 个线程都读到 8，都写回 7，库存只少 1。
     */
    @Test
    void unsafe_shouldLoseUpdatesWhenReadsAlign() {
        ConcurrentDeductReport report = concurrentDeductService.run(RACE_SKU, DeductMode.UNSAFE, 8, 1, 8, 0);
        assertEquals(8, report.successCount());
        assertEquals(7, report.finalStock());
        assertTrue(report.oversold(), report.toString());
    }

    /**
     * 条件更新不超卖，卖完为止。
     */
    @Test
    void conditional_shouldNotOversell() {
        ConcurrentDeductReport report = concurrentDeductService.run(RACE_SKU, DeductMode.CONDITIONAL, 12, 1, 10, 0);
        assertEquals(10, report.successCount());
        assertEquals(2, report.insufficientCount());
        assertEquals(0, report.finalStock());
        assertFalse(report.oversold(), report.toString());
    }

    /**
     * 同一版本一起更新时只有一个赢家，不重试就不会把库存扣光，但也不会扣成负数。
     */
    @Test
    void optimisticWithoutRetry_shouldConflictAndLeaveStock() {
        ConcurrentDeductReport report = concurrentDeductService.run(RACE_SKU, DeductMode.OPTIMISTIC, 8, 1, 10, 0);
        assertEquals(1, report.successCount(), report.toString());
        assertEquals(7, report.conflictCount(), report.toString());
        assertEquals(9, report.finalStock());
        assertFalse(report.oversold());
    }

    /**
     * 冲突后按新版本重试，最终成功次数等于库存。
     */
    @Test
    void optimisticRetry_shouldDrainStockWithoutOversell() {
        ConcurrentDeductReport report = concurrentDeductService.run(RACE_SKU, DeductMode.OPTIMISTIC_RETRY, 12, 1, 10, 0);
        assertEquals(10, report.successCount(), report.toString());
        assertEquals(2, report.insufficientCount(), report.toString());
        assertEquals(0, report.conflictCount(), report.toString());
        assertEquals(0, report.finalStock());
        assertFalse(report.oversold());
    }

    /**
     * 持锁期间停留，临界区重叠必须是 1，库存扣完且不超卖。
     */
    @Test
    void pessimistic_shouldSerializeCriticalSection() {
        ConcurrentDeductReport report = concurrentDeductService.run(RACE_SKU, DeductMode.PESSIMISTIC, 8, 1, 8, 30);
        assertEquals(8, report.successCount(), report.toString());
        assertEquals(0, report.finalStock());
        assertEquals(1, report.maxOverlap(), report.toString());
        assertFalse(report.oversold());
    }

    /**
     * 两行交叉加锁必须被数据库判成死锁，不能只是一直等到超时。
     */
    @Test
    void deadlock_shouldBeDetected() {
        DeadlockReport report = deadlockDemoService.demonstrate();
        assertTrue(report.deadlockObserved(), report.toString());
        assertTrue("DEADLOCK".equals(report.leftOutcome()) || "DEADLOCK".equals(report.rightOutcome()));
    }

    /**
     * HTTP 死锁接口把同一份报告返回出来。
     */
    @Test
    void deadlockEndpoint_shouldReportDeadlock() throws Exception {
        mockMvc.perform(post("/api/db-lock/deadlock"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.deadlockObserved").value(true));
    }

    /**
     * 重置接口把版本拨回 0，避免手动点过扣减后版本越积越高看不清。
     */
    @Test
    void reset_shouldRestoreStockAndVersion() throws Exception {
        DeductResult once = stockDeductService.optimisticOnce(1L, 1, null);
        assertTrue(once.success());
        mockMvc.perform(post("/api/db-lock/stocks/1/reset").param("stock", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stock").value(5))
                .andExpect(jsonPath("$.data.version").value(0));
    }
}
