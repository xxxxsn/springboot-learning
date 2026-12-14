package com.xiesn.springboot.dblock.repo;

import com.xiesn.springboot.dblock.domain.SkuStock;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 库存 SQL。这里不做事务边界：锁能守多久取决于调用方有没有把这些语句放进同一个 Spring 事务。
 * <p>用 {@link JdbcClient} 而不是 ORM，是为了让 {@code FOR UPDATE} 和版本条件出现在源码里，读代码就能对上数据库行为。</p>
 */
@Repository
public class StockRepository {

    /**
     * 列名和 H2 未加引号的标识符大小写无关，显式写出是为了和建表语句一一对应。
     */
    private static final RowMapper<SkuStock> MAPPER = (rs, rowNum) -> new SkuStock(
            rs.getLong("id"),
            rs.getString("sku_code"),
            rs.getInt("stock"),
            rs.getInt("version"));

    private final JdbcClient jdbc;

    /**
     * @param jdbc Boot 在存在 DataSource 时自动提供
     */
    public StockRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 普通读取，不加锁。乐观锁和条件更新的「看一眼」用它；这个读到的值不能单独当作还能卖的证据。
     *
     * @param id 商品主键
     * @return 行不存在时为空
     */
    public Optional<SkuStock> findById(long id) {
        return jdbc.sql("""
                        SELECT id, sku_code, stock, version
                        FROM sku_stock
                        WHERE id = :id
                        """)
                .param("id", id)
                .query(MAPPER)
                .optional();
    }

    /**
     * 当前事务内锁定这一行。别的事务要读这行的 {@code FOR UPDATE}，或更新这行，都会等到本事务结束。
     * <p>锁在事务提交或回滚时释放。如果调用方没有事务，语句结束连接就回到自动提交，锁立刻没了，
     * 后面的 Java 判断等于没加锁。</p>
     *
     * @param id 商品主键
     * @return 行不存在时为空，此时也不会留下锁
     */
    public Optional<SkuStock> findByIdForUpdate(long id) {
        return jdbc.sql("""
                        SELECT id, sku_code, stock, version
                        FROM sku_stock
                        WHERE id = :id
                        FOR UPDATE
                        """)
                .param("id", id)
                .query(MAPPER)
                .optional();
    }

    /**
     * 全部商品，按主键排序，方便接口对照。
     *
     * @return 库存列表
     */
    public List<SkuStock> findAll() {
        return jdbc.sql("""
                        SELECT id, sku_code, stock, version
                        FROM sku_stock
                        ORDER BY id
                        """)
                .query(MAPPER)
                .list();
    }

    /**
     * 把库存写成调用方算好的绝对值，故意不带 {@code stock >=} 条件。
     * 两个事务读到同一个旧值时，后提交的会盖掉先提交的扣减。
     *
     * @param id       商品
     * @param newStock 内存里算出来的新库存
     * @return 影响行数
     */
    public int overwriteStock(long id, int newStock) {
        return jdbc.sql("""
                        UPDATE sku_stock
                        SET stock = :stock
                        WHERE id = :id
                        """)
                .param("stock", newStock)
                .param("id", id)
                .update();
    }

    /**
     * 单条语句里同时判断和扣减。数据库在更新这一行时持有的短锁，保证不会出现两个事务都通过检查的情况。
     * 不加版本号，用来说明「库存这种计数器」不一定要乐观锁。
     *
     * @param id  商品
     * @param qty 扣减数量，调用方保证为正
     * @return 1 表示扣成了，0 表示库存不够或行不存在
     */
    public int conditionalDecrease(long id, int qty) {
        return jdbc.sql("""
                        UPDATE sku_stock
                        SET stock = stock - :qty
                        WHERE id = :id
                          AND stock >= :qty
                        """)
                .param("qty", qty)
                .param("id", id)
                .update();
    }

    /**
     * 乐观锁更新。版本和库存都放进 WHERE：只检查版本仍可能在重试间隙把库存扣成负数，
     * 只检查库存则两个旧版本会互相覆盖。两个条件一起才是「不超卖，且同一版本只有一个赢家」。
     *
     * @param id      商品
     * @param qty     扣减数量
     * @param version 本次读到的版本
     * @return 1 表示这个版本还在并且库存够；0 表示版本变了或库存不够
     */
    public int optimisticDecrease(long id, int qty, int version) {
        return jdbc.sql("""
                        UPDATE sku_stock
                        SET stock = stock - :qty,
                            version = version + 1
                        WHERE id = :id
                          AND version = :version
                          AND stock >= :qty
                        """)
                .param("qty", qty)
                .param("id", id)
                .param("version", version)
                .update();
    }

    /**
     * 悲观锁已经占住行之后的扣减。WHERE 不再重复版本条件，因为别的事务改不了这行；
     * 仍保留 {@code stock >= qty}，防止调用方在加锁之后用了一个过期的 Java 变量。
     *
     * @param id  商品
     * @param qty 扣减数量
     * @return 影响行数，持锁且判断正确时应为 1
     */
    public int decreaseUnderLock(long id, int qty) {
        return jdbc.sql("""
                        UPDATE sku_stock
                        SET stock = stock - :qty,
                            version = version + 1
                        WHERE id = :id
                          AND stock >= :qty
                        """)
                .param("qty", qty)
                .param("id", id)
                .update();
    }

    /**
     * 把一行拨回指定库存和版本 0。并发演示每次开跑前调用，避免用例之间残留。
     *
     * @param id    商品
     * @param stock 新库存
     * @return 影响行数
     */
    public int reset(long id, int stock) {
        return jdbc.sql("""
                        UPDATE sku_stock
                        SET stock = :stock,
                            version = 0
                        WHERE id = :id
                        """)
                .param("stock", stock)
                .param("id", id)
                .update();
    }
}
