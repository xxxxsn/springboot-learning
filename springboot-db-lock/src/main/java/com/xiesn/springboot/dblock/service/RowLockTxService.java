package com.xiesn.springboot.dblock.service;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.dblock.config.DbLockProperties;
import com.xiesn.springboot.dblock.error.DbLockErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 在一个事务里按给定顺序锁两行。等待对端的代码必须留在事务方法里面：
 * 出了方法事务就提交，第一行的锁已经放了，后面再锁第二行只是普通排队，构不成死锁。
 */
@Service
public class RowLockTxService {

    private static final Logger log = LoggerFactory.getLogger(RowLockTxService.class);

    private final JdbcClient jdbc;
    private final DbLockProperties properties;

    /**
     * @param jdbc       直接锁 lock_row，不走库存仓库，避免扣减用例和死锁用例抢同一行
     * @param properties 等待对端的上限
     */
    public RowLockTxService(JdbcClient jdbc, DbLockProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    /**
     * 先锁 {@code firstId}，确认对端也锁住了它的第一行，再锁 {@code secondId}。
     * 两个线程分别用 (1,2) 和 (2,1) 调用时，第二步会形成环，数据库应挑一个事务回滚。
     * <p>超时设成 15 秒，比行锁等待和对端等待都长，避免 Spring 先把事务掐断，看不出是死锁还是超时配置。</p>
     *
     * @param firstId  本线程先锁的行
     * @param secondId 本线程后锁的行
     * @param ready    本线程锁住第一行后放开
     * @param peer     等待对端锁住它的第一行
     * @return 两行都锁到时返回线程名。死锁方不会正常返回，异常会把本事务回滚并放锁
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 15, rollbackFor = Exception.class)
    public String lockInOrder(long firstId, long secondId, CountDownLatch ready, CountDownLatch peer) {
        String thread = Thread.currentThread().getName();
        lockRow(firstId);
        log.info("[db-lock] {} 已持有 lock_row.id={}，等待对端", thread, firstId);
        ready.countDown();
        if (!awaitPeer(peer)) {
            // 对端没来通常是它卡在第一行，说明库没有按行加锁，或者连接池把两个事务串到了一条连接上。
            throw new BusinessException(DbLockErrorCode.DEADLOCK,
                    thread + " 等对端超过 " + properties.getDeadlockPeerWaitMillis() + "ms，死锁环没有形成");
        }
        log.info("[db-lock] {} 开始锁第二行 lock_row.id={}", thread, secondId);
        lockRow(secondId);
        log.info("[db-lock] {} 两行都锁到了", thread);
        return thread;
    }

    /**
     * {@code FOR UPDATE} 锁住一行。查不到说明初始化数据没跑，继续等只会产生锁等待超时，不如立刻失败。
     *
     * @param id 行主键
     */
    private void lockRow(long id) {
        Long found = jdbc.sql("""
                        SELECT id
                        FROM lock_row
                        WHERE id = :id
                        FOR UPDATE
                        """)
                .param("id", id)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new BusinessException(DbLockErrorCode.NOT_FOUND, "死锁演示行不存在: " + id));
        if (found != id) {
            throw new BusinessException(DbLockErrorCode.NOT_FOUND, "死锁演示行不存在: " + id);
        }
    }

    /**
     * 等待对端。中断要恢复标记再抛出，否则上层会以为这次等待是正常超时。
     *
     * @param peer 对端的就绪闩
     * @return 时限内对端已经持有它的第一行
     */
    private boolean awaitPeer(CountDownLatch peer) {
        try {
            return peer.await(properties.getDeadlockPeerWaitMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(DbLockErrorCode.BAD_REQUEST, "等待对端持锁时被中断");
        }
    }
}
