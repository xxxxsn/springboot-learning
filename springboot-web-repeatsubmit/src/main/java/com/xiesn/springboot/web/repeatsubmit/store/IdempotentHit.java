package com.xiesn.springboot.web.repeatsubmit.store;

/**
 * 一次幂等查询的结果。
 *
 * @param value    第一次业务方法的返回值
 * @param replayed 为 true 表示没有再次执行业务
 */
public record IdempotentHit(Object value, boolean replayed) {
}
