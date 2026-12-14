package com.xiesn.springboot.zklock.config;

import com.xiesn.springboot.common.util.StringUtils;
import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.CuratorFrameworkFactory;
import org.apache.curator.retry.ExponentialBackoffRetry;
import org.apache.curator.test.InstanceSpec;
import org.apache.curator.test.TestingServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.ObjectProvider;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 创建 Curator 客户端。嵌入式模式下先起一台 TestingServer，再连它。
 */
@Configuration
@EnableConfigurationProperties(ZkLockProperties.class)
public class ZkLockConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ZkLockConfiguration.class);

    /**
     * 学习用的单机 ZooKeeper。关掉 AdminServer，避免它默认占用 8080。
     *
     * @return 已启动的测试服务器
     * @throws Exception 端口或数据目录无法准备
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "zk.lock", name = "mode", havingValue = "embedded", matchIfMissing = true)
    public TestingServer zkTestingServer() throws Exception {
        Map<String, Object> custom = new LinkedHashMap<>();
        custom.put("admin.enableServer", "false");
        InstanceSpec spec = new InstanceSpec(null, -1, -1, -1, true, -1, -1, -1, custom);
        TestingServer server = new TestingServer(spec, true);
        log.info("[zk-lock] embedded TestingServer connectString={}", server.getConnectString());
        return server;
    }

    /**
     * 全模块共用一个会话。锁配方都从这里拿客户端。
     *
     * @param properties 连接配置
     * @param servers    仅嵌入式模式有实例
     * @return 已连接的客户端
     * @throws InterruptedException 等待连接被中断
     */
    @Bean(destroyMethod = "close")
    public CuratorFramework curatorFramework(ZkLockProperties properties, ObjectProvider<TestingServer> servers)
            throws InterruptedException {
        validate(properties);
        String connectString = resolveConnectString(properties, servers.getIfAvailable());
        CuratorFramework client = CuratorFrameworkFactory.builder()
                .connectString(connectString)
                .sessionTimeoutMs(properties.getSessionTimeoutMs())
                .connectionTimeoutMs(properties.getConnectionTimeoutMs())
                .retryPolicy(new ExponentialBackoffRetry(200, 5))
                .build();
        client.start();
        int waitMs = properties.getConnectionTimeoutMs();
        if (!client.blockUntilConnected(waitMs, TimeUnit.MILLISECONDS)) {
            client.close();
            throw new IllegalStateException("ZooKeeper 在 " + waitMs + "ms 内未连上: " + connectString);
        }
        log.info("[zk-lock] curator connected mode={} connectString={} basePath={}",
                properties.getMode(), connectString, properties.getBasePath());
        return client;
    }

    /**
     * 嵌入式用 TestingServer 的随机端口；外部模式用配置里的连接串。
     *
     * @param properties 连接配置
     * @param server     嵌入式服务器，外部模式为 null
     * @return Curator 连接串
     */
    private static String resolveConnectString(ZkLockProperties properties, TestingServer server) {
        if (properties.getMode() == ZkLockProperties.Mode.EMBEDDED) {
            if (server == null) {
                throw new IllegalStateException("embedded 模式未创建 TestingServer");
            }
            return server.getConnectString();
        }
        return properties.getConnectString();
    }

    /**
     * 把会让锁路径或外部连接直接失败的配置挡在启动阶段。
     *
     * @param properties 连接配置
     */
    private static void validate(ZkLockProperties properties) {
        String basePath = properties.getBasePath();
        if (StringUtils.isBlank(basePath) || !basePath.startsWith("/") || basePath.endsWith("/")) {
            throw new IllegalStateException("zk.lock.base-path 必须是以 / 开头且不以 / 结尾的绝对路径");
        }
        if (properties.getMode() == ZkLockProperties.Mode.EXTERNAL && StringUtils.isBlank(properties.getConnectString())) {
            throw new IllegalStateException("external 模式需要 zk.lock.connect-string");
        }
    }
}
