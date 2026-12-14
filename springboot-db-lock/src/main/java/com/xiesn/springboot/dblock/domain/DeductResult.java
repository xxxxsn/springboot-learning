package com.xiesn.springboot.dblock.domain;

/**
 * 一次扣减的观察结果。stockBefore 在条件更新下只是写完之后反推的，并发时不要拿它当决策依据。
 *
 * @param success       是否扣成了
 * @param mode          使用的写法
 * @param outcome       成功、不足或冲突
 * @param skuId         商品
 * @param qty           本次想扣的数量
 * @param stockBefore   本次看到的扣前库存；冲突失败时是重读之后的库存
 * @param stockAfter    扣后库存；失败时与扣前相同
 * @param versionBefore 扣前版本
 * @param versionAfter  扣后版本
 * @param reason        给人看的原因，说明这次为什么成功或失败
 */
public record DeductResult(
        boolean success,
        DeductMode mode,
        DeductOutcome outcome,
        long skuId,
        int qty,
        int stockBefore,
        int stockAfter,
        int versionBefore,
        int versionAfter,
        String reason) {
}
