package com.xiesn.springboot.zklock.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * ZooKeeper 锁的连接方式。默认嵌入式，避免学习时先装集群。
 */
@ConfigurationProperties(prefix = "zk.lock")
public class ZkLockProperties {

    /**
     * 锁服务器从哪来。
     */
    public enum Mode {
        /** 本进程启动 Curator {@code TestingServer} */
        EMBEDDED,
        /** 使用 {@link #connectString} 指向已有集群 */
        EXTERNAL
    }

    /** 默认嵌入式，测试和 {@code spring-boot:run} 都不依赖外部端口 */
    private Mode mode = Mode.EMBEDDED;

    /** external 模式的连接串，例如 {@code 127.0.0.1:2181} */
    private String connectString = "127.0.0.1:2181";

    /** 会话超时。客户端进程消失后，临时节点最迟在这个时间后消失，锁随之释放 */
    private int sessionTimeoutMs = 40_000;

    /** 启动时等待连上的最长时间 */
    private int connectionTimeoutMs = 15_000;

    /** 锁路径前缀，必须是绝对路径 */
    private String basePath = "/locks";

    /**
     * @return 当前模式
     */
    public Mode getMode() {
        return mode;
    }

    /**
     * @param mode 嵌入式或外部集群
     */
    public void setMode(Mode mode) {
        this.mode = mode;
    }

    /**
     * @return 外部集群连接串
     */
    public String getConnectString() {
        return connectString;
    }

    /**
     * @param connectString host:port，多个地址用逗号分隔
     */
    public void setConnectString(String connectString) {
        this.connectString = connectString;
    }

    /**
     * @return 会话超时毫秒
     */
    public int getSessionTimeoutMs() {
        return sessionTimeoutMs;
    }

    /**
     * @param sessionTimeoutMs 会话超时毫秒
     */
    public void setSessionTimeoutMs(int sessionTimeoutMs) {
        this.sessionTimeoutMs = sessionTimeoutMs;
    }

    /**
     * @return 连接超时毫秒
     */
    public int getConnectionTimeoutMs() {
        return connectionTimeoutMs;
    }

    /**
     * @param connectionTimeoutMs 连接超时毫秒
     */
    public void setConnectionTimeoutMs(int connectionTimeoutMs) {
        this.connectionTimeoutMs = connectionTimeoutMs;
    }

    /**
     * @return 锁路径前缀
     */
    public String getBasePath() {
        return basePath;
    }

    /**
     * @param basePath 以 / 开头的前缀
     */
    public void setBasePath(String basePath) {
        this.basePath = basePath;
    }
}
