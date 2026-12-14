package com.xiesn.springboot.redis.lua.domain;

/**
 * 转账结果。fromAfter 与 toAfter 在失败时仍返回当前余额，方便看出钱没有移动。
 *
 * @param success        是否两边都改了
 * @param outcome        结局
 * @param from           转出账户名
 * @param to             转入账户名
 * @param amount         金额
 * @param fromAfter      转出余额，账户不存在时为 null
 * @param toAfter        转入余额，账户不存在时为 null
 * @param execution      EVALSHA 或 EVAL
 * @param fellBackToEval 是否回退
 * @param reason         原因
 */
public record TransferChange(
        boolean success,
        ScriptOutcome outcome,
        String from,
        String to,
        int amount,
        Integer fromAfter,
        Integer toAfter,
        String execution,
        boolean fellBackToEval,
        String reason) {
}
