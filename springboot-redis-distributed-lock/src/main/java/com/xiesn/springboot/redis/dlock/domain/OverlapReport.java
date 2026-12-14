package com.xiesn.springboot.redis.dlock.domain;

/**
 * 多线程抢同一把锁的结果。maxOverlap 大于 1 说明临界区重叠，锁没有守住。
 *
 * @param key            业务 key
 * @param threads        线程数
 * @param entered        拿到锁并进入临界区的次数
 * @param timedOut       等待超时的次数
 * @param maxOverlap     临界区里同时出现的最大线程数
 * @param watchdog       是否开了看门狗
 */
public record OverlapReport(String key, int threads, int entered, int timedOut, int maxOverlap, boolean watchdog) {
}
