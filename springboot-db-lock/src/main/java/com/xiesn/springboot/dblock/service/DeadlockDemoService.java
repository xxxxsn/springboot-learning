package com.xiesn.springboot.dblock.service;

import com.xiesn.springboot.dblock.domain.DeadlockReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.stereotype.Service;

import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 安排两个事务以相反顺序锁住 lock_row 的 1 和 2。
 * <p>必须从本类调用 {@link RowLockTxService}，不能在锁服务内部再起线程调自己，否则进不了事务代理，
 * {@code FOR UPDATE} 会在语句结束时随自动提交释放，两边都锁不住对方正在等的那一行。</p>
 */
@Service
public class DeadlockDemoService {

    private static final Logger log = LoggerFactory.getLogger(DeadlockDemoService.class);

    private final RowLockTxService rowLockTxService;

    /**
     * @param rowLockTxService 真正开事务锁行的 Bean
     */
    public DeadlockDemoService(RowLockTxService rowLockTxService) {
        this.rowLockTxService = rowLockTxService;
    }

    /**
     * 跑一次交叉加锁。一方被选为死锁牺牲者并回滚，另一方通常能在牺牲者放锁后锁完两行。
     * 两边都报死锁也可以接受：检测发生时数据库可能同时中止环上的事务。两边都只是超时则说明没有形成行锁环。
     *
     * @return 两侧结局
     */
    public DeadlockReport demonstrate() {
        CountDownLatch leftReady = new CountDownLatch(1);
        CountDownLatch rightReady = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> left = pool.submit(() -> runSide("deadlock-left", 1, 2, leftReady, rightReady));
            Future<String> right = pool.submit(() -> runSide("deadlock-right", 2, 1, rightReady, leftReady));
            Side leftSide = awaitSide("left", left);
            Side rightSide = awaitSide("right", right);
            boolean observed = "DEADLOCK".equals(leftSide.outcome()) || "DEADLOCK".equals(rightSide.outcome());
            log.info("[db-lock] 死锁演示 left={} right={} observed={}", leftSide.outcome(), rightSide.outcome(),
                    observed);
            return new DeadlockReport(observed, leftSide.outcome(), rightSide.outcome(), leftSide.detail(),
                    rightSide.detail(), hint(observed));
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * 在工人线程里改名再进事务，日志里能分清是哪一侧持有哪一行。
     */
    private String runSide(String threadName, long firstId, long secondId, CountDownLatch ready, CountDownLatch peer) {
        Thread.currentThread().setName(threadName);
        return rowLockTxService.lockInOrder(firstId, secondId, ready, peer);
    }

    /**
     * 等待一侧结束。20 秒覆盖事务超时和行锁等待，到点仍不返回就记为 TIMEOUT，不让接口挂死。
     *
     * @param name   左侧或右侧
     * @param future 该侧任务
     * @return 结局和说明
     */
    private static Side awaitSide(String name, Future<String> future) {
        try {
            String winner = future.get(20, TimeUnit.SECONDS);
            return new Side("SUCCESS", winner + " 在对端让出行锁后锁住了两行");
        } catch (TimeoutException ex) {
            return new Side("TIMEOUT", name + " 超过 20 秒没有结束");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new Side("INTERRUPTED", name + " 等待被中断");
        } catch (ExecutionException ex) {
            Throwable root = rootCause(ex.getCause());
            if (isDeadlock(ex.getCause())) {
                return new Side("DEADLOCK", root.getClass().getSimpleName() + ": " + root.getMessage());
            }
            return new Side("ERROR", root.getClass().getSimpleName() + ": " + root.getMessage());
        }
    }

    /**
     * 沿 cause 链判断是不是死锁牺牲者。锁等待超时的文案是 timeout，不能算成死锁，否则排障时会把两种失败混在一起。
     *
     * @param error 工人线程抛出的异常
     * @return 数据库或 Spring 已经标明这是死锁
     */
    static boolean isDeadlock(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof DeadlockLoserDataAccessException) {
                return true;
            }
            if (current instanceof SQLException sql) {
                String state = sql.getSQLState() == null ? "" : sql.getSQLState();
                String message = sql.getMessage() == null ? "" : sql.getMessage().toLowerCase();
                // 40001 是事务回滚类 SQLState。H2 的死锁文案带 deadlock，锁超时不会带这个词。
                if (state.startsWith("40") && message.contains("deadlock")) {
                    return true;
                }
            }
            String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase();
            if (current.getClass().getSimpleName().toLowerCase().contains("deadlock") || message.contains("deadlock")) {
                return true;
            }
            Throwable next = current.getCause();
            if (next == current) {
                break;
            }
            current = next;
        }
        return false;
    }

    /**
     * @param error 起始异常
     * @return 最里层原因，方便接口展示数据库原文
     */
    private static Throwable rootCause(Throwable error) {
        Throwable current = error == null ? new IllegalStateException("空异常") : error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    /**
     * @param observed 是否看到死锁
     * @return 给读者的提示
     */
    private static String hint(boolean observed) {
        if (observed) {
            return "一方 DEADLOCK、另一方 SUCCESS 是常见结果：牺牲者回滚放锁后，幸存者把第二行锁上。"
                    + " 两边都是 DEADLOCK 也可以。锁释放是事务回滚的结果，不是业务代码手动解锁。";
        }
        return "没有死锁。先看日志里两侧是否都打印了「已持有」：没有的话，第一行就互相挡住了，多半是表锁而不是行锁；"
                + " 有的话，检查等待是不是写在了事务方法外面，锁在等待前已经被提交放掉。";
    }

    /**
     * 一侧的结局。
     *
     * @param outcome SUCCESS / DEADLOCK / TIMEOUT / ERROR / INTERRUPTED
     * @param detail  说明
     */
    private record Side(String outcome, String detail) {
    }
}
