package com.xiesn.springboot.web.repeatsubmit.store;

/**
 * 只应该执行一次的业务调用。
 */
@FunctionalInterface
public interface IdempotentAction {

    /**
     * 执行业务。
     *
     * @return 要被记住的返回值
     * @throws Throwable 业务失败。失败不写入幂等记录，同一键可以再试
     */
    Object run() throws Throwable;
}
