package com.xiesn.springboot.dblock.domain;

/**
 * 两线程交叉锁两行的结果。deadlockObserved 为 false 时，多半是锁没有留在事务里，或者库只做了表锁。
 *
 * @param deadlockObserved 至少一方被数据库判定为死锁
 * @param leftOutcome      left 线程的结局：SUCCESS / DEADLOCK / TIMEOUT / ERROR
 * @param rightOutcome     right 线程的结局
 * @param leftDetail       left 的异常或成功说明
 * @param rightDetail      right 的异常或成功说明
 * @param hint             该怎么读这个结果
 */
public record DeadlockReport(
        boolean deadlockObserved,
        String leftOutcome,
        String rightOutcome,
        String leftDetail,
        String rightDetail,
        String hint) {
}
