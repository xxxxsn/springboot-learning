package com.xiesn.springboot.redis.dlock.web;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.redis.dlock.domain.LockSnapshot;
import com.xiesn.springboot.redis.dlock.domain.OverlapReport;
import com.xiesn.springboot.redis.dlock.domain.UnlockResult;
import com.xiesn.springboot.redis.dlock.error.LockErrorCode;
import com.xiesn.springboot.redis.dlock.lock.RedisLockClient;
import com.xiesn.springboot.redis.dlock.service.AnnotatedCriticalSection;
import com.xiesn.springboot.redis.dlock.service.LockCriticalSection;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 锁的 HTTP 入口。一次请求里完成获取和释放，不把令牌交回浏览器再拿来解锁。
 * 那样做既跨线程（线程本地表对不上），也会把令牌暴露给任何一个调用方。
 */
@RestController
@RequestMapping("/api/redis-lock")
public class RedisLockController {

    private final RedisLockClient lockClient;
    private final LockCriticalSection criticalSection;
    private final AnnotatedCriticalSection annotated;
    private final int port;

    /**
     * @param lockClient       锁客户端
     * @param criticalSection  编程式并发
     * @param annotated        注解并发和重入
     * @param port             端口
     */
    public RedisLockController(RedisLockClient lockClient, LockCriticalSection criticalSection,
                               AnnotatedCriticalSection annotated, @Value("${server.port}") int port) {
        this.lockClient = lockClient;
        this.criticalSection = criticalSection;
        this.annotated = annotated;
        this.port = port;
    }

    /**
     * 总览。
     *
     * @return 端口和观察方式
     */
    @GetMapping("/overview")
    public R<Map<String, Object>> overview() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("module", "springboot-redis-distributed-lock");
        body.put("port", port);
        body.put("logPrefix", "[dlock]");
        body.put("watch", "并发看 maxOverlap；看门狗看续期日志；错误令牌解锁应得到 NOT_OWNER 且 key 还在");
        body.put("redis", "默认 127.0.0.1:6379。测试另起 redis-server，避免 SCRIPT 和 key 串到别的模块");
        return R.ok(body);
    }

    /**
     * 查看一把锁。
     *
     * @param key 业务 key
     * @return 快照
     */
    @GetMapping("/inspect")
    public R<LockSnapshot> inspect(@RequestParam String key) {
        return R.ok(lockClient.inspect(key));
    }

    /**
     * 多线程抢同一把锁。
     *
     * @param request 线程数、租约、是否看门狗
     * @return 重叠报告
     */
    @PostMapping("/concurrent")
    public R<OverlapReport> concurrent(@RequestBody ConcurrentRequest request) {
        int threads = request.threads() == null ? 4 : request.threads();
        long wait = request.waitMillis() == null ? 3_000L : request.waitMillis();
        long lease = request.leaseMillis() == null ? 5_000L : request.leaseMillis();
        long hold = request.holdMillis() == null ? 50L : request.holdMillis();
        boolean watchdog = request.watchdog() != null && request.watchdog();
        return R.ok(criticalSection.concurrent(request.key(), threads, wait, lease, watchdog, hold));
    }

    /**
     * 注解锁。name 会进 SpEL。
     *
     * @param name       业务名
     * @param holdMillis 停留
     * @return 当前观察到的最大重叠。单次调用只有 1
     */
    @PostMapping("/annotated")
    public R<Map<String, Object>> annotated(@RequestParam String name,
                                            @RequestParam(defaultValue = "0") long holdMillis) {
        annotated.resetOverlap();
        annotated.enter(name, holdMillis);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("maxOverlap", annotated.maxOverlap());
        body.put("reentry", annotated.outer(name));
        return R.ok(body);
    }

    /**
     * 先拿锁，再用错误令牌去解。正确结果是 NOT_OWNER，而且快照里的令牌不变。最后用持有线程自己的解锁把锁还掉。
     *
     * @param key 业务 key
     * @return 错误令牌的结果和当时的快照
     */
    @PostMapping("/mismatch")
    public R<Map<String, Object>> mismatch(@RequestParam String key) {
        String token = lockClient.tryLock(key, 0, 5_000, false);
        if (token == null) {
            throw new BusinessException(LockErrorCode.TIMEOUT, "演示锁被占用: " + key);
        }
        try {
            UnlockResult wrong = lockClient.unlockWithToken(key, token + "-not-mine");
            LockSnapshot stillHeld = lockClient.inspect(key);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("wrongUnlock", wrong);
            body.put("tokenUnchanged", token.equals(stillHeld.token()));
            body.put("snapshot", stillHeld);
            return R.ok(body);
        } finally {
            lockClient.unlock(key);
        }
    }

    /**
     * @param key         业务 key
     * @param threads     线程数
     * @param waitMillis  等待
     * @param leaseMillis 租约
     * @param watchdog    是否续期，缺省 false，方便先看到互斥而不是续期
     * @param holdMillis  临界区停留
     */
    public record ConcurrentRequest(String key, Integer threads, Long waitMillis, Long leaseMillis, Boolean watchdog,
                                    Long holdMillis) {
    }
}
