package com.xiesn.springboot.dblock.domain;

/**
 * 一次扣减的业务结局。和 HTTP 是否 200 分开：并发报告里会同时出现多种结局。
 */
public enum DeductOutcome {

    /** 库存已减少 */
    SUCCESS,

    /** 看到的库存不够，没有写 */
    INSUFFICIENT,

    /** 版本对不上，库存可能还够，但这次不能写 */
    CONFLICT
}
