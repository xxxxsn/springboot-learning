package com.xiesn.springboot.redis.lua.domain;

/**
 * 一次脚本调用的原始结果。
 *
 * @param value          脚本返回的整数
 * @param execution      EVALSHA 或 EVAL
 * @param fellBackToEval 这次是因为 SHA 失效才改走 EVAL
 */
public record ScriptCall(long value, String execution, boolean fellBackToEval) {
}
