package com.xiesn.springboot.redis.dlock.domain;

/**
 * 锁 key 的当前样子。pttlMillis 为 -2 表示 key 不存在，-1 表示没有过期时间（本模块正常路径不应出现）。
 *
 * @param exists     key 是否还在
 * @param token      持有者令牌，不存在时为 null
 * @param count      重入次数，不存在时为 null
 * @param pttlMillis 剩余毫秒
 */
public record LockSnapshot(boolean exists, String token, Integer count, long pttlMillis) {
}
