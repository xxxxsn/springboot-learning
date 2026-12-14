package com.xiesn.springboot.redis.lua.domain;

/**
 * 一次库存扣减的观察结果。非原子写法也会返回 SUCCESS，超卖要看并发报告，而不是看这一次自己有没有写回去。
 *
 * @param success        这次调用有没有把值写回去
 * @param atomic        是否走了 Lua
 * @param outcome        业务结局
 * @param sku            商品
 * @param qty            扣减数量
 * @param stockAfter     写完后的库存；失败时是当前值，key 不存在时为 null
 * @param execution      EVALSHA、EVAL，或非原子路径的 GET-SET
 * @param fellBackToEval 是否发生过 SHA 回退
 * @param reason         原因
 */
public record StockChange(
        boolean success,
        boolean atomic,
        ScriptOutcome outcome,
        String sku,
        int qty,
        Integer stockAfter,
        String execution,
        boolean fellBackToEval,
        String reason) {
}
