package com.xiesn.springboot.dblock.service;

import com.xiesn.springboot.dblock.domain.DeductMode;
import com.xiesn.springboot.dblock.domain.DeductOutcome;
import com.xiesn.springboot.dblock.domain.DeductResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 乐观锁重试。单独一个 Bean，是为了每次调用都走进 {@link StockDeductService} 的事务代理。
 * <p>如果把循环写在 {@code optimisticOnce} 同一个类里自己调自己，事务注解不会再生效，
 * 几次尝试会挤在调用方偶然带上的那一个事务里，版本读到的快照也不再是「一次一次提交」。</p>
 */
@Service
public class OptimisticRetryService {

    private static final Logger log = LoggerFactory.getLogger(OptimisticRetryService.class);

    private final StockDeductService stockDeductService;

    /**
     * @param stockDeductService 单次乐观锁事务
     */
    public OptimisticRetryService(StockDeductService stockDeductService) {
        this.stockDeductService = stockDeductService;
    }

    /**
     * 冲突就换新版本再试。库存不足和成功都停止：前者再试也写不进去，后者已经扣过了。
     * 次数用尽仍冲突时把最后一次冲突返回给调用方，不在这里无限循环，避免数据库抖动时把线程占死。
     *
     * @param skuId       商品
     * @param qty         扣减数量
     * @param maxAttempts 含第一次在内的尝试上限，至少为 1
     * @return 最后一次尝试的结果。mode 改成 OPTIMISTIC_RETRY，便于和「只试一次」区分
     */
    public DeductResult deduct(long skuId, int qty, int maxAttempts) {
        int attempts = Math.max(maxAttempts, 1);
        DeductResult last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            // 重试不再插屏障。屏障只能用一次，而且第二次再等会把已经结束的线程漏掉。
            last = stockDeductService.optimisticOnce(skuId, qty, null);
            if (last.outcome() != DeductOutcome.CONFLICT) {
                return withMode(last);
            }
            log.info("[db-lock] 乐观锁冲突后重试 skuId={} attempt={}/{}", skuId, attempt, attempts);
        }
        return withMode(last);
    }

    /**
     * 单次方法返回的 mode 固定是 OPTIMISTIC。对外改成重试模式，报告里才能看出走了重试。
     *
     * @param source 单次结果
     * @return 同一结局，mode 改为 OPTIMISTIC_RETRY
     */
    private static DeductResult withMode(DeductResult source) {
        return new DeductResult(source.success(), DeductMode.OPTIMISTIC_RETRY, source.outcome(), source.skuId(),
                source.qty(), source.stockBefore(), source.stockAfter(), source.versionBefore(),
                source.versionAfter(), source.reason());
    }
}
