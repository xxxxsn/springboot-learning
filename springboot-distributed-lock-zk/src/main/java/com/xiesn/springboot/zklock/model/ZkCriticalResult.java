package com.xiesn.springboot.zklock.model;

/**
 * 一次临界区调用的结果。{@code reentered=false} 且 {@code acquired=true} 表示第一把拿到了，第二次没有。
 *
 * @param kind      配方
 * @param resource  资源名
 * @param holder    调用方标识，只记日志和响应，不写进锁节点
 * @param acquired  第一次是否拿到
 * @param reentered 同一把锁对象的第二次获取是否成功
 * @param waitedMs  第一次获取耗时
 * @param holdMs    在临界区内停留的时间
 * @param lockPath  ZK 父路径
 */
public record ZkCriticalResult(
        String kind,
        String resource,
        String holder,
        boolean acquired,
        boolean reentered,
        long waitedMs,
        long holdMs,
        String lockPath
) {
}
