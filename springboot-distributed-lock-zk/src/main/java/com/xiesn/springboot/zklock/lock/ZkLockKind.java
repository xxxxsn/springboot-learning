package com.xiesn.springboot.zklock.lock;

/**
 * 本模块对照的四种持锁方式。读和写共用同一条 Curator 读写锁路径。
 */
public enum ZkLockKind {

    /** 可重入公平互斥 */
    MUTEX("InterProcessMutex", "同实例同线程可重入", "独占",
            "临时顺序节点，按创建顺序排队"),

    /** 信号量租约数为 1，不可重入 */
    SEMAPHORE_MUTEX("InterProcessSemaphoreMutex", "不可重入", "独占",
            "maxLeases=1；同一实例再次获取会等到超时"),

    /** 读写锁的读侧，没有更早的写节点时可以共享 */
    READ("InterProcessReadWriteLock.readLock", "同实例同线程可重入", "读共享",
            "多个读可以同时持有；持有读锁时不能再升级成写锁"),

    /** 读写锁的写侧，独占，允许降级成读 */
    WRITE("InterProcessReadWriteLock.writeLock", "同实例同线程可重入", "独占",
            "可先拿写锁再拿读锁然后放开写锁；后来的写要等读结束");

    private final String recipe;
    private final String reentrant;
    private final String exclusion;
    private final String summary;

    /**
     * @param recipe    Curator 类或方法
     * @param reentrant 重入说明
     * @param exclusion 同时能有几个持有者
     * @param summary   和另外几种锁的差别
     */
    ZkLockKind(String recipe, String reentrant, String exclusion, String summary) {
        this.recipe = recipe;
        this.reentrant = reentrant;
        this.exclusion = exclusion;
        this.summary = summary;
    }

    /**
     * @return Curator 配方名
     */
    public String getRecipe() {
        return recipe;
    }

    /**
     * @return 重入行为
     */
    public String getReentrant() {
        return reentrant;
    }

    /**
     * @return 排他还是共享
     */
    public String getExclusion() {
        return exclusion;
    }

    /**
     * @return 一句话差别
     */
    public String getSummary() {
        return summary;
    }
}
