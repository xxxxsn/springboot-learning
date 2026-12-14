package com.xiesn.springboot.redis.dlock.lock;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.redis.dlock.config.DistributedLockProperties;
import com.xiesn.springboot.redis.dlock.domain.LockSnapshot;
import com.xiesn.springboot.redis.dlock.domain.UnlockResult;
import com.xiesn.springboot.redis.dlock.error.LockErrorCode;
import com.xiesn.springboot.redis.dlock.script.LockScriptCatalog;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 单机 Redis 上的锁客户端。持有关系记在线程本地：令牌不能放到请求参数里传来传去，否则任意调用方都能解锁。
 * <p>看门狗是本进程里的定时任务。进程被杀掉之后没有人续期，锁会在租约结束时自己消失，这是故意的。
 * 不把「进程还活着」做成无限期的锁，否则实例宕机后业务会一直等。</p>
 */
@Component
public class RedisLockClient {

    private static final Logger log = LoggerFactory.getLogger(RedisLockClient.class);
    private static final int MAX_KEY_LENGTH = 128;

    private final StringRedisTemplate redis;
    private final LockScriptCatalog scripts;
    private final DistributedLockProperties properties;
    private final String instanceId = UUID.randomUUID().toString().substring(0, 8);
    private final ThreadLocal<Map<String, Hold>> holds = ThreadLocal.withInitial(HashMap::new);
    private final ScheduledExecutorService watchdogPool = Executors.newScheduledThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "dlock-watchdog");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * @param redis      字符串模板，令牌按原文写入 hash
     * @param scripts    三段 Lua
     * @param properties key 前缀
     */
    public RedisLockClient(StringRedisTemplate redis, LockScriptCatalog scripts, DistributedLockProperties properties) {
        this.redis = redis;
        this.scripts = scripts;
        this.properties = properties;
    }

    /**
     * 在等待时间内反复尝试。每次尝试都是一次脚本，不把 SETNX 和 EXPIRE 拆开。
     * Redis 不可用时立刻失败，不再把等待时间耗完：继续等也不会把锁变安全。
     *
     * @param rawKey      业务 key，会再加前缀
     * @param waitMillis  最长等待。0 表示只试一次
     * @param leaseMillis 租约，必须为正
     * @param watchdog    是否续期
     * @return 拿到锁时的令牌；超时返回 null
     */
    public String tryLock(String rawKey, long waitMillis, long leaseMillis, boolean watchdog) {
        String fullKey = fullKey(rawKey);
        requireLease(leaseMillis);
        Map<String, Hold> owned = holds.get();
        Hold existing = owned.get(fullKey);
        String token = existing == null ? newToken() : existing.token;
        long wait = Math.max(waitMillis, 0);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(wait);
        while (true) {
            long code = eval(scripts.acquire(), fullKey, token, Long.toString(leaseMillis));
            if (code == 1 || code == 2) {
                remember(fullKey, existing, token, leaseMillis, watchdog, code);
                log.info("[dlock] 拿到锁 key={} reenter={} watchdog={} thread={}", rawKey, code == 2, watchdog,
                        Thread.currentThread().getName());
                return token;
            }
            if (code != 0) {
                throw new BusinessException(LockErrorCode.BAD_REQUEST, "获取脚本返回了未约定的值: " + code);
            }
            if (wait == 0 || System.nanoTime() >= deadline) {
                log.info("[dlock] 获取锁超时 key={} waitMs={}", rawKey, wait);
                return null;
            }
            sleepUntilRetry(deadline);
        }
    }

    /**
     * 用当前线程记下的令牌解锁。没有令牌就什么都不删：线程池复用时，误 DEL 会打开别人的临界区。
     *
     * @param rawKey 业务 key
     * @return 解锁结果
     */
    public UnlockResult unlock(String rawKey) {
        String fullKey = fullKey(rawKey);
        Hold hold = holds.get().get(fullKey);
        if (hold == null) {
            log.warn("[dlock] 当前线程没有持有锁，跳过释放 key={}", rawKey);
            return UnlockResult.NOT_HELD;
        }
        long code = eval(scripts.unlock(), fullKey, hold.token, Long.toString(hold.leaseMillis));
        if (code == 2) {
            log.info("[dlock] 重入减一，锁仍由当前线程持有 key={}", rawKey);
            return UnlockResult.REENTERED;
        }
        forget(fullKey);
        if (code == 1) {
            log.info("[dlock] 释放锁 key={}", rawKey);
            return UnlockResult.RELEASED;
        }
        if (code == 0) {
            log.error("[dlock] 解锁时 key 已经不在，租约可能先到期了 key={}", rawKey);
            return UnlockResult.GONE;
        }
        log.error("[dlock] 解锁令牌不匹配，没有删除别人的锁 key={}", rawKey);
        return UnlockResult.NOT_OWNER;
    }

    /**
     * 用调用方给出的令牌试一次解锁，不看线程本地表。用来演示令牌错误时脚本会拒绝 DEL。
     * 正常业务不要走这里。
     *
     * @param rawKey 业务 key
     * @param token  调用方声称的令牌
     * @return 脚本结果。不会改当前线程的持有表
     */
    public UnlockResult unlockWithToken(String rawKey, String token) {
        if (token == null || token.isBlank()) {
            throw new BusinessException(LockErrorCode.BAD_REQUEST, "token 不能为空");
        }
        long code = eval(scripts.unlock(), fullKey(rawKey), token, "1000");
        return switch ((int) code) {
            case 1 -> UnlockResult.RELEASED;
            case 2 -> UnlockResult.REENTERED;
            case 0 -> UnlockResult.GONE;
            case -1 -> UnlockResult.NOT_OWNER;
            default -> throw new BusinessException(LockErrorCode.REDIS_UNAVAILABLE, "解锁脚本返回了未约定的值: " + code);
        };
    }

    /**
     * 查看锁的令牌、重入次数和剩余租约。
     *
     * @param rawKey 业务 key
     * @return 快照
     */
    public LockSnapshot inspect(String rawKey) {
        String fullKey = fullKey(rawKey);
        Map<Object, Object> fields = redis.opsForHash().entries(fullKey);
        Long pttl = redis.getExpire(fullKey, TimeUnit.MILLISECONDS);
        long ttl = pttl == null ? -2L : pttl;
        if (fields.isEmpty()) {
            return new LockSnapshot(false, null, null, ttl);
        }
        Object token = fields.get("token");
        Object count = fields.get("count");
        Integer parsedCount = count == null ? null : Integer.valueOf(count.toString());
        return new LockSnapshot(true, token == null ? null : token.toString(), parsedCount, ttl);
    }

    /**
     * 只删除本模块前缀下的 key，测试用来隔离用例。
     */
    public void deleteOwnedKeys() {
        List<String> found = new ArrayList<>();
        ScanOptions options = ScanOptions.scanOptions().match(properties.getKeyPrefix() + "*").count(200).build();
        try (Cursor<String> cursor = redis.scan(options)) {
            cursor.forEachRemaining(found::add);
        }
        if (!found.isEmpty()) {
            redis.delete(found);
        }
    }

    /**
     * 停掉看门狗线程。正在持有的锁不再续期，交给租约过期。
     */
    @PreDestroy
    public void shutdown() {
        watchdogPool.shutdownNow();
    }

    /**
     * 记下持有关系，并在需要时启动看门狗。code 为 1 且本地已经有记录，说明租约曾经断过又被同一令牌重新拿到，旧的续期任务不能再留。
     */
    private void remember(String fullKey, Hold existing, String token, long leaseMillis, boolean watchdog, long code) {
        if (existing == null) {
            Hold created = new Hold(token, leaseMillis);
            holds.get().put(fullKey, created);
            if (watchdog) {
                startWatchdog(fullKey, created);
            }
            return;
        }
        existing.leaseMillis = leaseMillis;
        if (code == 1) {
            existing.lost.set(false);
            existing.failures = 0;
            existing.cancelWatchdog();
            if (watchdog) {
                startWatchdog(fullKey, existing);
            }
        }
    }

    /**
     * 周期大约是租约的三分之一，并且用 fixed-delay：上一次续期没回来之前不排下一次，避免 Redis 变慢时请求堆叠。
     * 第一次也要等一个周期。获取脚本刚刚设置过过期时间，立刻再续一次只是多一次往返。
     */
    private void startWatchdog(String fullKey, Hold hold) {
        long period = Math.max(50L, hold.leaseMillis / 3);
        hold.renewTask = watchdogPool.scheduleWithFixedDelay(() -> renew(fullKey, hold), period, period,
                TimeUnit.MILLISECONDS);
    }

    /**
     * 续期失败不一定马上放弃。一次网络抖动不应该把锁判死；连续三次仍失败，就停止续期并打上丢失标记。
     * 续期脚本返回 0 则是锁已经换了主人，必须立刻停，否则会把别人的租约续长。
     */
    private void renew(String fullKey, Hold hold) {
        if (hold.lost.get()) {
            hold.cancelWatchdog();
            return;
        }
        try {
            long code = eval(scripts.renew(), fullKey, hold.token, Long.toString(hold.leaseMillis));
            if (code == 1) {
                hold.failures = 0;
                log.info("[dlock] 看门狗续期 key={} leaseMs={}", fullKey, hold.leaseMillis);
                return;
            }
            hold.lost.set(true);
            hold.cancelWatchdog();
            log.error("[dlock] 续期时锁已经不是自己的，停止看门狗 key={}", fullKey);
        } catch (RuntimeException ex) {
            hold.failures++;
            log.warn("[dlock] 续期失败第 {} 次 key={}", hold.failures, fullKey, ex);
            if (hold.failures >= 3) {
                hold.lost.set(true);
                hold.cancelWatchdog();
            }
        }
    }

    /**
     * 从持有表拿掉并停掉看门狗。表空了要 {@link ThreadLocal#remove()}，容器线程会被复用。
     */
    private void forget(String fullKey) {
        Map<String, Hold> owned = holds.get();
        Hold hold = owned.remove(fullKey);
        if (hold != null) {
            hold.cancelWatchdog();
        }
        if (owned.isEmpty()) {
            holds.remove();
        }
    }

    /**
     * @param script 脚本
     * @param key    完整 key
     * @param args   ARGV
     * @return 整数
     */
    private long eval(RedisScript<Long> script, String key, String... args) {
        try {
            // String[] 不能当成 Object[] 传给可变参数，否则运行时会把整段数组当成一个 ARGV。
            Object[] argv = new Object[args.length];
            System.arraycopy(args, 0, argv, 0, args.length);
            Long value = redis.execute(script, List.of(key), argv);
            if (value == null) {
                throw new BusinessException(LockErrorCode.REDIS_UNAVAILABLE, "锁脚本没有返回值");
            }
            return value;
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new BusinessException(LockErrorCode.REDIS_UNAVAILABLE, "执行锁脚本失败: " + rootMessage(ex));
        }
    }

    /**
     * 等到下一次尝试或到截止时间。间隔 50 毫秒是为了不把 Redis 打满。
     * 生产上更常见的是锁释放时发布通知再唤醒；这里留着睡眠，日志里能看到「在等」。
     *
     * @param deadline 截止时间，纳秒
     */
    private static void sleepUntilRetry(long deadline) {
        long remainMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        long sleep = Math.min(50L, Math.max(remainMs, 1L));
        try {
            Thread.sleep(sleep);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(LockErrorCode.TIMEOUT, "等待分布式锁时被中断");
        }
    }

    /**
     * @param rawKey 业务 key
     * @return 带前缀的 Redis key
     */
    private String fullKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank() || rawKey.length() > MAX_KEY_LENGTH || containsWhitespace(rawKey)) {
            throw new BusinessException(LockErrorCode.BAD_REQUEST, "锁 key 不能为空、不能有空白，且最长 " + MAX_KEY_LENGTH);
        }
        return properties.getKeyPrefix() + rawKey.trim();
    }

    /**
     * @param leaseMillis 租约
     */
    private static void requireLease(long leaseMillis) {
        if (leaseMillis <= 0) {
            throw new BusinessException(LockErrorCode.BAD_REQUEST, "leaseMillis 必须大于 0");
        }
    }

    /**
     * 令牌带上实例和线程，是为了日志里能看出是谁。重入必须复用第一次的令牌，不能每次都换新的。
     *
     * @return 新令牌
     */
    private String newToken() {
        return instanceId + ":" + Thread.currentThread().threadId() + ":" + UUID.randomUUID();
    }

    /**
     * @param value 业务 key
     * @return 含空白
     */
    private static boolean containsWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param error 驱动异常
     * @return 最里层说明
     */
    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getMessage();
    }

    /**
     * 当前线程对一把锁的本地记录。count 放在 Redis 里，这里只留令牌和续期任务。
     */
    private static final class Hold {
        private final String token;
        private final AtomicBoolean lost = new AtomicBoolean();
        private long leaseMillis;
        private int failures;
        private volatile ScheduledFuture<?> renewTask;

        private Hold(String token, long leaseMillis) {
            this.token = token;
            this.leaseMillis = leaseMillis;
        }

        private void cancelWatchdog() {
            ScheduledFuture<?> task = renewTask;
            if (task != null) {
                task.cancel(false);
            }
        }
    }
}
