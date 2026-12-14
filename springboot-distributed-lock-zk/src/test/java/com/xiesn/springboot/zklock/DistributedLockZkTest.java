package com.xiesn.springboot.zklock;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.concurrent.TimeUnit;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 嵌入式 ZooKeeper 上核对四种 Curator 锁的差别。
 */
@SpringBootTest
@AutoConfigureMockMvc
class DistributedLockZkTest {

    @Autowired
    private MockMvc mockMvc;

    /**
     * 默认配置应连上进程内服务器，端口按 8000+436。
     */
    @Test
    void overview_showsEmbeddedZooKeeper() throws Exception {
        mockMvc.perform(get("/api/zk-lock/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.port").value(8436))
                .andExpect(jsonPath("$.data.mode").value("EMBEDDED"))
                .andExpect(jsonPath("$.data.connected").value(true))
                .andExpect(jsonPath("$.data.embeddedServer").value(true))
                .andExpect(jsonPath("$.data.basePath").value("/locks"))
                .andExpect(jsonPath("$.data.kinds.length()").value(4))
                .andExpect(jsonPath("$.data.kinds[0].recipe").value("InterProcessMutex"))
                .andExpect(jsonPath("$.data.contrastWithRedis").isNotEmpty());
    }

    /**
     * 互斥锁同一对象可重入，释放后下一次请求还能拿到。
     */
    @Test
    void critical_mutexReentersAndReleases() throws Exception {
        String body = """
                {"kind":"MUTEX","resource":"order-1001","holder":"worker-a","waitMs":8000,"holdMs":0,"reenter":true}
                """;
        mockMvc.perform(post("/api/zk-lock/critical").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.acquired").value(true))
                .andExpect(jsonPath("$.data.reentered").value(true))
                .andExpect(jsonPath("$.data.lockPath").value("/locks/mutex/order-1001"));

        mockMvc.perform(post("/api/zk-lock/critical").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.acquired").value(true));
    }

    /**
     * 信号量互斥锁第一次能拿到，同一对象的第二次不算重入；释放后下一次仍然能拿到。
     */
    @Test
    void critical_semaphoreMutexDoesNotReenter() throws Exception {
        String body = """
                {"kind":"SEMAPHORE_MUTEX","resource":"order-1001","holder":"worker-b","waitMs":8000,"holdMs":0,"reenter":true}
                """;
        mockMvc.perform(post("/api/zk-lock/critical").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.acquired").value(true))
                .andExpect(jsonPath("$.data.reentered").value(false))
                .andExpect(jsonPath("$.data.lockPath").value("/locks/semaphore-mutex/order-1001"));

        mockMvc.perform(post("/api/zk-lock/critical").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.acquired").value(true));
    }

    /**
     * 对照接口把重入、互斥、读共享、降级和禁止升级一次测完。
     */
    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void compare_reportsCuratorLockDifferences() throws Exception {
        mockMvc.perform(post("/api/zk-lock/compare").param("resource", "cmp436"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.mutexReentered").value(true))
                .andExpect(jsonPath("$.data.mutexOtherInstanceBlocked").value(true))
                .andExpect(jsonPath("$.data.semaphoreReentered").value(false))
                .andExpect(jsonPath("$.data.semaphorePeerBlocked").value(true))
                .andExpect(jsonPath("$.data.readReentered").value(true))
                .andExpect(jsonPath("$.data.readConcurrentHolders").value(3))
                .andExpect(jsonPath("$.data.writeReentered").value(true))
                .andExpect(jsonPath("$.data.writePeerBlocked").value(true))
                .andExpect(jsonPath("$.data.writeDowngradedToRead").value(true))
                .andExpect(jsonPath("$.data.readerEnteredAfterDowngrade").value(true))
                .andExpect(jsonPath("$.data.writerBlockedByReaders").value(true))
                .andExpect(jsonPath("$.data.readUpgradeToWriteBlocked").value(true));
    }

    /**
     * 查询参数里的斜杠不能拼进 ZK 路径。
     */
    @Test
    void compare_rejectsUnsafeResource() throws Exception {
        mockMvc.perform(post("/api/zk-lock/compare").param("resource", "bad/name"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(43600));
    }

    /**
     * 请求体里的资源名走校验，收成 common 的 400。
     */
    @Test
    void critical_rejectsBlankHolder() throws Exception {
        String body = """
                {"kind":"MUTEX","resource":"order-1001","holder":"","waitMs":1000,"holdMs":0,"reenter":false}
                """;
        mockMvc.perform(post("/api/zk-lock/critical").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }
}
