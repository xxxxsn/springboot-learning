package com.xiesn.springboot.redis.lua.domain;

/**
 * 同一库存上的并发扣减汇总。
 *
 * @param atomic            是否使用 Lua
 * @param threads           线程数
 * @param initialStock      开跑前写入的库存
 * @param successCount      自己认为写成功的次数
 * @param rejectedCount     库存不足的次数
 * @param finalStock        结束后的库存
 * @param oversold          实际减少量小于成功次数
 * @param explanation       说明
 */
public record ConcurrentStockReport(
        boolean atomic,
        int threads,
        int initialStock,
        int successCount,
        int rejectedCount,
        int finalStock,
        boolean oversold,
        String explanation) {
}
