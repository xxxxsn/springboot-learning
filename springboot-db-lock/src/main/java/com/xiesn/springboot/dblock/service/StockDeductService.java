package com.xiesn.springboot.dblock.service;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.dblock.config.DbLockProperties;
import com.xiesn.springboot.dblock.domain.DeductMode;
import com.xiesn.springboot.dblock.domain.DeductOutcome;
import com.xiesn.springboot.dblock.domain.DeductResult;
import com.xiesn.springboot.dblock.domain.SkuStock;
import com.xiesn.springboot.dblock.error.DbLockErrorCode;
import com.xiesn.springboot.dblock.repo.StockRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 四种单次扣减。重试循环不放在这里：{@code @Transactional} 包住整个重试会把连接占到最后一次，
 * 而且同类自调用不会重新进入事务代理。重试由 {@link OptimisticRetryService} 每次重新走进本类的事务方法。
 */
@Service
public class StockDeductService {

    private static final Logger log = LoggerFactory.getLogger(StockDeductService.class);

    private final StockRepository stockRepository;
    private final DbLockProperties properties;

    /**
     * @param stockRepository 库存 SQL
     * @param properties      不安全扣减的停顿
     */
    public StockDeductService(StockRepository stockRepository, DbLockProperties properties) {
        this.stockRepository = stockRepository;
        this.properties = properties;
    }

    /**
     * 列出全部库存。
     *
     * @return 按主键排序的行
     */
    public List<SkuStock> list() {
        return stockRepository.findAll();
    }

    /**
     * 读取一行，不存在时按业务错误抛出，避免接口把空指针返回成 500。
     *
     * @param skuId 商品
     * @return 当前行
     */
    public SkuStock get(long skuId) {
        return stockRepository.findById(skuId).orElseThrow(StockDeductService::notFound);
    }

    /**
     * 重置库存和版本。单独成事务，保证并发线程启动前能看见新值。
     *
     * @param skuId 商品
     * @param stock 新库存，不允许负数
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public void reset(long skuId, int stock) {
        if (stock < 0) {
            throw new BusinessException(DbLockErrorCode.BAD_REQUEST, "库存不能为负");
        }
        int affected = stockRepository.reset(skuId, stock);
        if (affected != 1) {
            throw notFound();
        }
        log.info("[db-lock] 重置库存 skuId={} stock={}", skuId, stock);
    }

    /**
     * 不安全扣减。故意不加事务：读和写各自动提交，中间的停顿或屏障就是丢失更新的窗口。
     * 即便包进同一个事务，只要写的是内存里算好的绝对值，READ COMMITTED 下后写仍会覆盖先写。
     *
     * @param skuId    商品
     * @param qty      扣减数量
     * @param afterRead 读完之后、写之前的钩子。测试用它把所有线程挡在同一时刻；为空则按配置停顿
     * @return 本次写回后的结果。方法自己认为成功，不代表没有覆盖别人
     */
    public DeductResult unsafe(long skuId, int qty, Runnable afterRead) {
        requirePositive(qty);
        SkuStock before = get(skuId);
        // 钩子放在判断之前，保证每个线程都读过旧值再互相放行。先返回的话，屏障另一侧会一直等。
        runHook(afterRead, properties.getUnsafePauseMillis());
        if (before.stock() < qty) {
            return result(DeductMode.UNSAFE, DeductOutcome.INSUFFICIENT, skuId, qty, before, before,
                    "读到的库存不够。这个判断发生在写入之前，挡不住别的事务用同一旧值覆盖");
        }
        int written = before.stock() - qty;
        int affected = stockRepository.overwriteStock(skuId, written);
        if (affected != 1) {
            throw notFound();
        }
        log.info("[db-lock] 不安全扣减 skuId={} read={} write={} thread={}", skuId, before.stock(), written,
                Thread.currentThread().getName());
        SkuStock after = new SkuStock(skuId, before.skuCode(), written, before.version());
        return result(DeductMode.UNSAFE, DeductOutcome.SUCCESS, skuId, qty, before, after,
                "按读到的旧值写回绝对值。并发时后写覆盖先写，成功次数会大于库存实际减少量");
    }

    /**
     * 条件更新。事务只是为了把「更新」和「更新后的读取」放在一起便于返回；防超卖靠的是 WHERE，不是这段 Java。
     *
     * @param skuId 商品
     * @param qty   扣减数量
     * @return 扣减结果
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public DeductResult conditional(long skuId, int qty) {
        requirePositive(qty);
        int affected = stockRepository.conditionalDecrease(skuId, qty);
        SkuStock now = get(skuId);
        if (affected == 1) {
            SkuStock before = new SkuStock(skuId, now.skuCode(), now.stock() + qty, now.version());
            log.info("[db-lock] 条件更新成功 skuId={} before={} after={}", skuId, before.stock(), now.stock());
            return result(DeductMode.CONDITIONAL, DeductOutcome.SUCCESS, skuId, qty, before, now,
                    "单条 UPDATE 在行上原子完成「还够不够」和扣减，临界区只有这一条语句");
        }
        log.info("[db-lock] 条件更新未命中 skuId={} stock={}", skuId, now.stock());
        return result(DeductMode.CONDITIONAL, DeductOutcome.INSUFFICIENT, skuId, qty, now, now,
                "影响行数为 0。库存不足，或行在更新前已经被扣完");
    }

    /**
     * 乐观锁只尝试一次。冲突时返回，不在这个事务里自旋：自旋会一直占着连接，失败的那次也没有要回滚的写入。
     *
     * @param skuId    商品
     * @param qty      扣减数量
     * @param afterRead 读到版本后的钩子。并发演示用它让所有线程拿着同一个旧版本一起更新
     * @return 成功、库存不足或版本冲突
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public DeductResult optimisticOnce(long skuId, int qty, Runnable afterRead) {
        requirePositive(qty);
        SkuStock before = get(skuId);
        runHook(afterRead, 0);
        if (before.stock() < qty) {
            return result(DeductMode.OPTIMISTIC, DeductOutcome.INSUFFICIENT, skuId, qty, before, before,
                    "读到的库存已经不够。这只是少打一次更新，真正防超卖的是 WHERE 里的 stock >= qty");
        }
        int affected = stockRepository.optimisticDecrease(skuId, qty, before.version());
        if (affected == 1) {
            SkuStock after = get(skuId);
            log.info("[db-lock] 乐观锁成功 skuId={} version={} -> {} stock={}", skuId, before.version(),
                    after.version(), after.stock());
            return result(DeductMode.OPTIMISTIC, DeductOutcome.SUCCESS, skuId, qty, before, after,
                    "版本仍是读到的那个，更新成功并把版本加一");
        }
        // 影响行数为 0 时分不清是版本变了还是库存刚好被扣完，再读一次才能告诉调用方该重试还是该停。
        SkuStock now = get(skuId);
        if (now.stock() < qty) {
            log.info("[db-lock] 乐观锁更新未命中且库存不足 skuId={} stock={} version={}", skuId, now.stock(),
                    now.version());
            return result(DeductMode.OPTIMISTIC, DeductOutcome.INSUFFICIENT, skuId, qty, now, now,
                    "更新没写上，重读发现库存已经不够");
        }
        log.info("[db-lock] 乐观锁冲突 skuId={} readVersion={} nowVersion={}", skuId, before.version(), now.version());
        return result(DeductMode.OPTIMISTIC, DeductOutcome.CONFLICT, skuId, qty, now, now,
                "版本已经变了，本次不能写。库存可能还够，需要用新版本重试");
    }

    /**
     * 悲观锁扣减。事务从方法入口开始，到返回才提交，{@code FOR UPDATE} 因此能罩住钩子和随后的更新。
     *
     * @param skuId         商品
     * @param qty           扣减数量
     * @param whileLockHeld 持锁期间执行的动作。测试用它证明第二个线程进不了临界区。
     *                      钩子里再去锁同一行会把自己卡死，因为本事务还没放锁
     * @return 扣减结果
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public DeductResult pessimistic(long skuId, int qty, Runnable whileLockHeld) {
        requirePositive(qty);
        SkuStock before = stockRepository.findByIdForUpdate(skuId).orElseThrow(StockDeductService::notFound);
        runHook(whileLockHeld, 0);
        if (before.stock() < qty) {
            log.info("[db-lock] 悲观锁下库存不足 skuId={} stock={} thread={}", skuId, before.stock(),
                    Thread.currentThread().getName());
            return result(DeductMode.PESSIMISTIC, DeductOutcome.INSUFFICIENT, skuId, qty, before, before,
                    "行锁内看到库存不足。空事务提交即可放锁，不必把库存不足当成回滚故障");
        }
        int affected = stockRepository.decreaseUnderLock(skuId, qty);
        if (affected != 1) {
            // 锁还在本事务里，这条更新却没写上，说明 WHERE 和加锁后的判断不一致，不能假装成功。
            throw new BusinessException(DbLockErrorCode.CONFLICT, "持有行锁时更新失败");
        }
        SkuStock after = get(skuId);
        log.info("[db-lock] 悲观锁扣减成功 skuId={} before={} after={} thread={}", skuId, before.stock(),
                after.stock(), Thread.currentThread().getName());
        return result(DeductMode.PESSIMISTIC, DeductOutcome.SUCCESS, skuId, qty, before, after,
                "FOR UPDATE 把这一行独占到事务结束，临界区里的判断不会和别人交错");
    }

    /**
     * 数量必须是正数。0 或负数会让条件更新变成「什么都不做还返回成功」。
     *
     * @param qty 扣减数量
     */
    static void requirePositive(int qty) {
        if (qty <= 0) {
            throw new BusinessException(DbLockErrorCode.BAD_REQUEST, "qty 必须大于 0");
        }
    }

    /**
     * 先跑钩子，没有钩子再考虑停顿。停顿只给不安全扣减的手动请求用。
     *
     * @param hook         调用方钩子，会原样抛出它里面的运行时异常
     * @param pauseMillis  钩子为空时的停顿
     */
    private static void runHook(Runnable hook, int pauseMillis) {
        if (hook != null) {
            hook.run();
            return;
        }
        if (pauseMillis <= 0) {
            return;
        }
        try {
            Thread.sleep(pauseMillis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(DbLockErrorCode.BAD_REQUEST, "扣减在读写窗口被中断");
        }
    }

    /**
     * @return 商品不存在
     */
    private static BusinessException notFound() {
        return new BusinessException(DbLockErrorCode.NOT_FOUND);
    }

    /**
     * 组装一次扣减结果。
     */
    private static DeductResult result(DeductMode mode, DeductOutcome outcome, long skuId, int qty,
                                       SkuStock before, SkuStock after, String reason) {
        return new DeductResult(outcome == DeductOutcome.SUCCESS, mode, outcome, skuId, qty,
                before.stock(), after.stock(), before.version(), after.version(), reason);
    }
}
