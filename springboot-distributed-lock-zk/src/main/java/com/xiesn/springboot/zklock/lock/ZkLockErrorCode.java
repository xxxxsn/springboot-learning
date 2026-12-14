package com.xiesn.springboot.zklock.lock;

import com.xiesn.springboot.common.result.ErrorCode;

/**
 * 本模块的业务错误码，段位从 43600 起，避开 common 的通用码。
 */
public enum ZkLockErrorCode implements ErrorCode {

    /** 资源名不能直接拼进 ZK 路径 */
    BAD_RESOURCE(43600, "锁资源名不合法"),

    /** 获取、释放或对照过程中 Curator 没有按预期完成 */
    LOCK_FAILED(43601, "ZooKeeper 锁操作失败"),

    /** 等待被中断，锁已尽量释放 */
    INTERRUPTED(43602, "等待锁被中断");

    private final int code;
    private final String message;

    /**
     * @param code    数字码
     * @param message 默认文案
     */
    ZkLockErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public int getCode() {
        return code;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String getMessage() {
        return message;
    }
}
