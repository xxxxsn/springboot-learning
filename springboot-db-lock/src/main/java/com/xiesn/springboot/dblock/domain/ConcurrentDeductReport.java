package com.xiesn.springboot.dblock.domain;

/**
 * 同一商品上多线程扣减的汇总。oversold 看的是「成功次数 × 数量」是否大于库存实际减少量。
 *
 * @param mode               写法
 * @param threads            线程数
 * @param qtyEach            每个线程扣多少
 * @param initialStock       开跑前重置成的库存
 * @param successCount       报成功的线程数
 * @param insufficientCount  报库存不足的线程数
 * @param conflictCount      报版本冲突的线程数
 * @param finalStock         全部结束后的库存
 * @param oversold           实际减少量小于成功扣减量
 * @param maxOverlap         临界区里同时出现的线程数；只有悲观锁会测量，其余为 0
 * @param elapsedMillis      墙钟耗时
 * @param explanation        这个结果对应的原因
 */
public record ConcurrentDeductReport(
        DeductMode mode,
        int threads,
        int qtyEach,
        int initialStock,
        int successCount,
        int insufficientCount,
        int conflictCount,
        int finalStock,
        boolean oversold,
        int maxOverlap,
        long elapsedMillis,
        String explanation) {
}
