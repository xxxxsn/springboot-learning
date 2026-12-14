package com.xiesn.springboot.redis.lua.domain;

/**
 * 并发转账汇总。sumConserved 为 false 说明有钱凭空增加或消失，脚本就不是原子的。
 *
 * @param threads       线程数
 * @param amountEach    每笔金额
 * @param successCount  成功笔数
 * @param rejectedCount 余额不足笔数
 * @param fromAfter     转出余额
 * @param toAfter       转入余额
 * @param sumBefore     开跑前两边之和
 * @param sumAfter      结束后两边之和
 * @param sumConserved  总和没有变
 */
public record TransferReport(
        int threads,
        int amountEach,
        int successCount,
        int rejectedCount,
        int fromAfter,
        int toAfter,
        int sumBefore,
        int sumAfter,
        boolean sumConserved) {
}
