package com.xiesn.springboot.dblock.domain;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.dblock.error.DbLockErrorCode;

import java.util.Locale;

/**
 * 五种扣库存写法。放在一个枚举里是为了让并发接口用同一个入口对照，而不是拆成五套 URL。
 */
public enum DeductMode {

    /** 读到内存里再把绝对值写回去，会丢更新 */
    UNSAFE,

    /** {@code UPDATE ... WHERE stock >= qty}，一条语句完成判断和扣减 */
    CONDITIONAL,

    /** 带版本号的条件更新，冲突时本次失败，调用方决定要不要重试 */
    OPTIMISTIC,

    /** 在乐观锁冲突上自动重试，直到成功或库存不足 */
    OPTIMISTIC_RETRY,

    /** {@code SELECT ... FOR UPDATE} 把行锁持有到事务结束 */
    PESSIMISTIC;

    /**
     * 解析接口上的 mode。接受大小写，也接受下划线，避免 HTTP 调用者猜连字符。
     *
     * @param raw 原始字符串
     * @return 扣减方式
     */
    public static DeductMode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(DbLockErrorCode.BAD_REQUEST, "mode 不能为空");
        }
        String key = raw.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        return switch (key) {
            case "unsafe" -> UNSAFE;
            case "conditional" -> CONDITIONAL;
            case "optimistic" -> OPTIMISTIC;
            case "optimistic-retry" -> OPTIMISTIC_RETRY;
            case "pessimistic" -> PESSIMISTIC;
            default -> throw new BusinessException(DbLockErrorCode.BAD_REQUEST, "不认识的 mode: " + raw);
        };
    }
}
