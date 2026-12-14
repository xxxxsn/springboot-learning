package com.xiesn.springboot.redis.lua.domain;

/**
 * 比较并设置的结果。
 *
 * @param success        是否写成了新值
 * @param outcome        结局
 * @param key            Redis key
 * @param expected       调用方以为的旧值
 * @param updated        想写成的新值
 * @param current        结束后的当前值，key 不存在时为 null
 * @param execution      EVALSHA 或 EVAL
 * @param fellBackToEval 是否回退
 * @param reason         原因
 */
public record CasChange(
        boolean success,
        ScriptOutcome outcome,
        String key,
        String expected,
        String updated,
        String current,
        String execution,
        boolean fellBackToEval,
        String reason) {
}
