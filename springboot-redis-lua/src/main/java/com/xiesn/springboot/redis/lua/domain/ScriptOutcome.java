package com.xiesn.springboot.redis.lua.domain;

/**
 * 脚本整数返回值在业务侧的名字。和 Redis 里的 1/0/-1 对应，接口不用记魔法数字。
 */
public enum ScriptOutcome {

    /** 脚本返回 1 */
    SUCCESS,

    /** 脚本返回 0，key 不存在 */
    MISSING,

    /** 脚本返回 -1，库存或余额不足，或 CAS 旧值不匹配 */
    REJECTED,

    /** 脚本返回 -2，参数或现存值不合法 */
    BAD_VALUE,

    /** 转账脚本返回 -3，转入账户不存在 */
    DEST_MISSING
}
