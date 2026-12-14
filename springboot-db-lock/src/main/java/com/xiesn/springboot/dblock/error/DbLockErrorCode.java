package com.xiesn.springboot.dblock.error;

import com.xiesn.springboot.common.result.ErrorCode;

/**
 * 本模块业务码，从 6800 起，避开 common 的 0/4xx/1000。
 */
public enum DbLockErrorCode implements ErrorCode {

    /** 库存不够，条件更新或持锁检查没有通过 */
    INSUFFICIENT(6801, "库存不足"),

    /** 版本号已经被别的事务写过，本次更新影响行数为 0 */
    CONFLICT(6802, "乐观锁冲突，请重试"),

    /** 两行交叉加锁，数据库选中本事务回滚 */
    DEADLOCK(6803, "检测到死锁，事务已回滚"),

    /** 主键不存在。和库存不足分开，避免把「行没了」说成「卖完了」 */
    NOT_FOUND(6804, "商品不存在"),

    /** threads / qty / mode 这类入参不合法 */
    BAD_REQUEST(6805, "请求参数错误");

    private final int code;
    private final String message;

    DbLockErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override
    public int getCode() {
        return code;
    }

    @Override
    public String getMessage() {
        return message;
    }
}
