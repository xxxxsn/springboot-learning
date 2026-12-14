package com.xiesn.springboot.zklock.model;

/**
 * 同一资源上四种配方的实测对照。期望值见模块 docs/05。
 *
 * @param resource                     调用方资源名，内部会再加后缀隔开各配方
 * @param mutexReentered               同一把 InterProcessMutex 第二次获取成功
 * @param mutexOtherInstanceBlocked    另一把同路径互斥锁在持有期间没有拿到
 * @param semaphoreReentered           信号量互斥锁的第二次获取。Curator 这把锁不可重入，应为 false
 * @param semaphorePeerBlocked         另一把信号量锁在持有期间没有拿到
 * @param readReentered                同一把读锁第二次获取成功
 * @param readConcurrentHolders        同时持有读锁的线程数
 * @param writeReentered               同一把写锁第二次获取成功
 * @param writePeerBlocked             另一把写锁在持有期间没有拿到
 * @param writeDowngradedToRead        持有写锁时，配对的读锁能够拿到
 * @param readerEnteredAfterDowngrade  写锁放开后，其他线程还能再拿读锁
 * @param writerBlockedByReaders       仍有读锁时，其他线程拿不到写锁
 * @param readUpgradeToWriteBlocked    只持有读锁时，同一线程拿不到写锁
 */
public record ZkLockCompareResult(
        String resource,
        boolean mutexReentered,
        boolean mutexOtherInstanceBlocked,
        boolean semaphoreReentered,
        boolean semaphorePeerBlocked,
        boolean readReentered,
        int readConcurrentHolders,
        boolean writeReentered,
        boolean writePeerBlocked,
        boolean writeDowngradedToRead,
        boolean readerEnteredAfterDowngrade,
        boolean writerBlockedByReaders,
        boolean readUpgradeToWriteBlocked
) {
}
