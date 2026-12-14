package com.xiesn.springboot.redis.dlock.service;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.redis.dlock.annotation.DistributedLock;
import com.xiesn.springboot.redis.dlock.error.LockErrorCode;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 注解锁的临界区。必须从 Spring 代理调用，测试和控制器都注入本 Bean，而不是 new。
 * 计数器是进程内的，只用来观察互斥，不是锁本身。
 */
@Service
public class AnnotatedCriticalSection {

    private final AtomicInteger inside = new AtomicInteger();
    private final AtomicInteger maxOverlap = new AtomicInteger();

    private final AnnotatedLockInner inner;

    /**
     * @param inner 另一把同样 key 的注解，用来看重入
     */
    public AnnotatedCriticalSection(AnnotatedLockInner inner) {
        this.inner = inner;
    }

    /**
     * 进入临界区。key 带参数名，两个不同的 name 不会互斥。
     *
     * @param name       业务名，参与 SpEL
     * @param holdMillis 停留
     */
    @DistributedLock(key = "'anno:' + #name", waitMillis = 3_000, leaseMillis = 8_000, watchdog = false)
    public void enter(String name, long holdMillis) {
        int now = inside.incrementAndGet();
        maxOverlap.accumulateAndGet(now, Math::max);
        try {
            if (holdMillis > 0) {
                Thread.sleep(holdMillis);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(LockErrorCode.BAD_REQUEST, "注解临界区被中断");
        } finally {
            inside.decrementAndGet();
        }
    }

    /**
     * 短等待，专门观察「别人持有时注解会超时」。主路径的 {@link #enter} 等 3 秒，不适合这条用例。
     *
     * @param name 业务名
     */
    @DistributedLock(key = "'slow:' + #name", waitMillis = 200, leaseMillis = 5_000, watchdog = false)
    public void enterSlow(String name) {
        // 超时用例不应进入这里。进来了说明锁没有挡住。
    }

    /**
     * 外层拿到锁后再进内层。两边的 SpEL 必须算出同一个 key，否则这不是重入，而是另一把锁。
     *
     * @param name 业务名
     * @return 内层返回值
     */
    @DistributedLock(key = "'re:' + #name", waitMillis = 500, leaseMillis = 5_000, watchdog = false)
    public String outer(String name) {
        return inner.inner(name);
    }

    /**
     * 拿到锁之后故意失败。切面的 finally 仍应把锁释放掉。
     */
    @DistributedLock(key = "'boom'", waitMillis = 1_000, leaseMillis = 5_000, watchdog = false)
    public void boom() {
        throw new BusinessException(LockErrorCode.BAD_REQUEST, "业务失败，锁仍应释放");
    }

    /**
     * @return 上次 {@link #resetOverlap()} 之后看到的最大重叠
     */
    public int maxOverlap() {
        return maxOverlap.get();
    }

    /**
     * 测试之间清掉计数。不清 Redis，Redis 由客户端按前缀删。
     */
    public void resetOverlap() {
        inside.set(0);
        maxOverlap.set(0);
    }
}
