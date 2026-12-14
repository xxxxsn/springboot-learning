package com.xiesn.springboot.dblock.domain;

/**
 * 库存行的当前快照。记录是只读的，避免服务层改到一半又把旧版本号传进 UPDATE。
 *
 * @param id       主键
 * @param skuCode  编码，只用于展示
 * @param stock    剩余数量
 * @param version  乐观锁版本，从 0 开始，每次乐观更新加一
 */
public record SkuStock(long id, String skuCode, int stock, int version) {
}
