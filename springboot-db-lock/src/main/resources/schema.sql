-- 教学库每次启动重建。H2 内存库配合 DB_CLOSE_DELAY=-1，避免连接归还后表被清掉。

DROP TABLE IF EXISTS sku_stock;
DROP TABLE IF EXISTS lock_row;

-- 库存行。version 只服务于乐观锁；悲观锁和条件更新不依赖它，但扣减成功时乐观锁会把它加一。
CREATE TABLE sku_stock (
    id        BIGINT       PRIMARY KEY,
    sku_code  VARCHAR(64)  NOT NULL,
    stock     INT          NOT NULL,
    version   INT          NOT NULL
);

-- 死锁演示用的两行。不放库存，避免和扣减用例互相挡锁。
CREATE TABLE lock_row (
    id        BIGINT       PRIMARY KEY,
    row_name  VARCHAR(64)  NOT NULL
);
