package com.xiesn.springboot.redis.dlock.service;

import com.xiesn.springboot.redis.dlock.annotation.DistributedLock;
import org.springframework.stereotype.Service;

/**
 * 第二层注解。和 {@link AnnotatedCriticalSection#outer(String)} 使用同一个 SpEL，验证同一线程重入。
 * 如果重入没实现，内层会把 500 毫秒的等待耗尽然后超时。
 */
@Service
public class AnnotatedLockInner {

    /**
     * @param name 与外层相同的业务名
     * @return 固定文案，表示两层都进来了
     */
    @DistributedLock(key = "'re:' + #name", waitMillis = 500, leaseMillis = 5_000, watchdog = false)
    public String inner(String name) {
        return "held:" + name;
    }
}
