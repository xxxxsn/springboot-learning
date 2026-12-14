package com.xiesn.springboot.redis.dlock;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.redis.dlock.domain.LockSnapshot;
import com.xiesn.springboot.redis.dlock.domain.OverlapReport;
import com.xiesn.springboot.redis.dlock.domain.UnlockResult;
import com.xiesn.springboot.redis.dlock.lock.RedisLockClient;
import com.xiesn.springboot.redis.dlock.service.AnnotatedCriticalSection;
import com.xiesn.springboot.redis.dlock.service.LockCriticalSection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 互斥、重入、错误令牌、看门狗和注解都打到真实 Redis。
 */
@SpringBootTest
@AutoConfigureMockMvc
class RedisDistributedLockIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RedisLockClient lockClient;

    @Autowired
    private LockCriticalSection criticalSection;

    @Autowired
    private AnnotatedCriticalSection annotated;

    /**
     * @param registry 把连接指到测试自己的 Redis
     */
    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        int port = RedisTestServer.port();
        registry.add("spring.data.redis.host", () -> "127.0.0.1");
        registry.add("spring.data.redis.port", () -> port);
    }

    /**
     * 清掉上一例留下的锁，避免租约还没到就影响下一例。
     */
    @BeforeEach
    void clean() {
        lockClient.deleteOwnedKeys();
        annotated.resetOverlap();
    }

    /**
     * 总览带端口。
     */
    @Test
    void overview_shouldExposePort() throws Exception {
        mockMvc.perform(get("/api/redis-lock/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.port").value(8096));
    }

    /**
     * 八个线程排队进入，临界区重叠必须是 1。
     */
    @Test
    void concurrent_shouldNotOverlap() {
        OverlapReport report = criticalSection.concurrent("order", 8, 3_000, 5_000, false, 40);
        assertEquals(8, report.entered(), report.toString());
        assertEquals(0, report.timedOut());
        assertEquals(1, report.maxOverlap(), report.toString());
    }

    /**
     * 同一线程重入：第二次不是超时，次数从 2 减到 1 再删掉。
     */
    @Test
    void reentry_shouldKeepLockUntilLastUnlock() throws Exception {
        assertNotNull(lockClient.tryLock("reentry", 0, 5_000, false));
        assertNotNull(lockClient.tryLock("reentry", 0, 5_000, false));
        assertEquals(2, lockClient.inspect("reentry").count());
        assertEquals(UnlockResult.REENTERED, lockClient.unlock("reentry"));
        assertTrue(lockClient.inspect("reentry").exists());
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> other = pool.submit(() -> lockClient.tryLock("reentry", 100, 1_000, false));
            assertNull(other.get(2, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(UnlockResult.RELEASED, lockClient.unlock("reentry"));
        assertFalse(lockClient.inspect("reentry").exists());
    }

    /**
     * 错误令牌不能删锁。接口和客户端走的是同一条脚本。
     */
    @Test
    void wrongToken_shouldNotDeleteLock() throws Exception {
        mockMvc.perform(post("/api/redis-lock/mismatch").param("key", "pay"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.wrongUnlock").value("NOT_OWNER"))
                .andExpect(jsonPath("$.data.tokenUnchanged").value(true));
        assertFalse(lockClient.inspect("pay").exists());
    }

    /**
     * 不开看门狗时，租约过后别人能拿到锁。原来的线程解锁必须发现令牌已经不是自己，不能把新锁删掉。
     */
    @Test
    void expiredLock_shouldNotBeDeletedByOldOwner() throws Exception {
        assertNotNull(lockClient.tryLock("expire", 0, 300, false));
        Thread.sleep(500);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch releaseOther = new CountDownLatch(1);
        AtomicReference<String> otherToken = new AtomicReference<>();
        try {
            Future<?> other = pool.submit(() -> {
                otherToken.set(lockClient.tryLock("expire", 1_000, 5_000, false));
                holding.countDown();
                await(releaseOther);
                lockClient.unlock("expire");
            });
            assertTrue(holding.await(3, TimeUnit.SECONDS));
            assertNotNull(otherToken.get());
            assertEquals(UnlockResult.NOT_OWNER, lockClient.unlock("expire"));
            assertEquals(otherToken.get(), lockClient.inspect("expire").token());
            releaseOther.countDown();
            other.get(3, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertFalse(lockClient.inspect("expire").exists());
    }

    /**
     * 看门狗在租约过半之后把 PTTL 续回去。不开的话这时 key 应该已经没了。
     */
    @Test
    void watchdog_shouldRefreshTtl() throws Exception {
        assertNotNull(lockClient.tryLock("dog", 0, 500, true));
        Thread.sleep(900);
        LockSnapshot alive = lockClient.inspect("dog");
        assertTrue(alive.exists(), alive.toString());
        assertEquals(UnlockResult.RELEASED, lockClient.unlock("dog"));

        assertNotNull(lockClient.tryLock("nodog", 0, 300, false));
        Thread.sleep(500);
        assertEquals(UnlockResult.GONE, lockClient.unlock("nodog"));
        assertFalse(lockClient.inspect("nodog").exists());
    }

    /**
     * 注解按参数拼 key，同一 name 不重叠；外层再调内层是重入，不会超时。
     */
    @Test
    void annotation_shouldExcludeSameKeyAndAllowReentry() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            Future<?> first = pool.submit(() -> annotated.enter("sku", 80));
            Future<?> second = pool.submit(() -> annotated.enter("sku", 80));
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, annotated.maxOverlap());
        assertEquals("held:sku", annotated.outer("sku"));

        BusinessException error = assertThrows(BusinessException.class, annotated::boom);
        assertEquals(9604, error.getErrorCode().getCode());
        assertFalse(lockClient.inspect("boom").exists());
    }

    /**
     * 别人占着锁时，注解在等待结束后拒绝进入方法。
     */
    @Test
    void annotation_shouldTimeoutWhenHeld() throws Exception {
        ExecutorService holder = Executors.newSingleThreadExecutor();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            holder.submit(() -> {
                lockClient.tryLock("slow:busy", 0, 5_000, false);
                held.countDown();
                await(release);
                lockClient.unlock("slow:busy");
            });
            assertTrue(held.await(2, TimeUnit.SECONDS));
            BusinessException error = assertThrows(BusinessException.class, () -> annotated.enterSlow("busy"));
            assertEquals(9601, error.getErrorCode().getCode());
        } finally {
            release.countDown();
            holder.shutdownNow();
        }
        mockMvc.perform(post("/api/redis-lock/concurrent")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"http\",\"threads\":4,\"waitMillis\":2000,\"leaseMillis\":5000,\"holdMillis\":30}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.maxOverlap").value(1))
                .andExpect(jsonPath("$.data.entered").value(4));
    }

    /**
     * @param latch 等待闩
     */
    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(3, TimeUnit.SECONDS)) {
                throw new IllegalStateException("等待对端释放超时");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
