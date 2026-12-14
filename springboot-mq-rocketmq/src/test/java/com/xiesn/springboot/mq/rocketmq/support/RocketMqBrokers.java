package com.xiesn.springboot.mq.rocketmq.support;

import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.client.producer.DefaultMQProducer;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 给集成测试准备 RocketMQ 5.3.2。
 * <p>9876 和 10911 都已经能连上时直接复用，方便本机先 docker compose 再跑测试。
 * 否则使用 ROCKETMQ_HOME，或 /opt/rocketmq-5.3.2，或下载官方二进制。
 * 官方脚本默认堆是 4g/8g，这里用 JAVA_OPT_EXT 把最后一个 -Xmx 压到 256m。</p>
 */
public final class RocketMqBrokers {

    private static final Object LOCK = new Object();
    private static volatile boolean ready;

    private RocketMqBrokers() {
    }

    /**
     * 阻塞到 NameServer 和 Broker 可连接。失败时带上日志尾部抛出。
     */
    public static void ensureStarted() {
        if (ready) {
            return;
        }
        synchronized (LOCK) {
            if (ready) {
                return;
            }
            if (!(portOpen(9876) && portOpen(10911))) {
                startBinary();
            }
            waitPort(9876, 60, "NameServer");
            waitPort(10911, 90, "Broker");
            // 主题不存在时，消费者要等下一次路由刷新（默认约 30 秒）才订阅得上。
            // 请求-响应和事务消息会在这窗口里超时。先把案例 Topic 建出来。
            createTopics(List.of(
                    "rmq124-sync", "rmq124-async", "rmq124-oneway", "rmq124-tag", "rmq124-sql",
                    "rmq124-orderly", "rmq124-concurrent", "rmq124-delay-level", "rmq124-delay-seconds",
                    "rmq124-batch", "rmq124-tx", "rmq124-rpc"
            ));
            ready = true;
        }
    }

    private static void startBinary() {
        Path home = resolveHome();
        Path work = Path.of("/tmp/rocketmq-learning");
        try {
            Files.createDirectories(work.resolve("store"));
            Path conf = work.resolve("broker.conf");
            Files.writeString(conf, brokerConf());
            String heap = "-Xms256m -Xmx256m -Xmn96m -XX:MaxDirectMemorySize=256m "
                    + "-XX:MetaspaceSize=64m -XX:MaxMetaspaceSize=128m";
            if (!portOpen(9876)) {
                start(home, work.resolve("namesrv.out"), heap, home.resolve("bin/mqnamesrv").toString());
            }
            waitPort(9876, 60, "NameServer");
            if (!portOpen(10911)) {
                start(home, work.resolve("broker.out"), heap,
                        home.resolve("bin/mqbroker").toString(),
                        "-n", "127.0.0.1:9876",
                        "-c", conf.toString());
            }
        } catch (IOException ex) {
            throw new IllegalStateException("启动 RocketMQ 失败", ex);
        }
    }

    private static void start(Path home, Path logFile, String heap, String... command) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(home.resolve("bin").toFile());
        builder.redirectErrorStream(true);
        builder.redirectOutput(logFile.toFile());
        builder.environment().put("JAVA_HOME", System.getProperty("java.home"));
        builder.environment().put("JAVA_OPT_EXT", heap);
        builder.start();
    }

    private static Path resolveHome() {
        String env = System.getenv("ROCKETMQ_HOME");
        if (env != null && Files.isRegularFile(Path.of(env, "bin/mqnamesrv"))) {
            return Path.of(env);
        }
        Path opt = Path.of("/opt/rocketmq-5.3.2");
        if (Files.isRegularFile(opt.resolve("bin/mqnamesrv"))) {
            return opt;
        }
        Path link = Path.of("/opt/rocketmq-all-5.3.2-bin-release");
        if (Files.isRegularFile(link.resolve("bin/mqnamesrv"))) {
            return link;
        }
        return download();
    }

    /**
     * 下载官方 5.3.2 二进制到用户缓存。测试机没有 Docker 时仍能把 Broker 拉起来。
     */
    private static Path download() {
        Path cache = Path.of(System.getProperty("user.home"), ".cache", "springboot-learning");
        Path home = cache.resolve("rocketmq-all-5.3.2-bin-release");
        if (Files.isRegularFile(home.resolve("bin/mqnamesrv"))) {
            return home;
        }
        Path zip = cache.resolve("rocketmq-all-5.3.2-bin-release.zip");
        try {
            Files.createDirectories(cache);
            if (!Files.isRegularFile(zip)) {
                java.net.URI uri = java.net.URI.create(
                        "https://archive.apache.org/dist/rocketmq/5.3.2/rocketmq-all-5.3.2-bin-release.zip");
                try (InputStream in = uri.toURL().openStream()) {
                    Files.copy(in, zip);
                }
            }
            unzip(zip, cache);
        } catch (IOException ex) {
            throw new IllegalStateException("下载 RocketMQ 5.3.2 失败。可先执行 docker compose --profile rocketmq up -d，或设置 ROCKETMQ_HOME", ex);
        }
        if (!Files.isRegularFile(home.resolve("bin/mqnamesrv"))) {
            throw new IllegalStateException("解压后找不到 mqnamesrv: " + home);
        }
        return home;
    }

    private static void unzip(Path zip, Path dest) throws IOException {
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                Path target = dest.resolve(entry.getName()).normalize();
                if (!target.startsWith(dest)) {
                    throw new IOException("非法压缩路径: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(in, target);
                }
            }
        }
    }

    private static void waitPort(int port, int seconds, String name) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < deadline) {
            if (portOpen(port)) {
                return;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("等待 " + name + " 被中断", ex);
            }
        }
        throw new IllegalStateException(name + " 端口 " + port + " 未就绪\n" + tailLogs());
    }

    private static boolean portOpen(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 300);
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    private static String tailLogs() {
        StringBuilder builder = new StringBuilder();
        for (String name : List.of("namesrv.out", "broker.out")) {
            Path file = Path.of("/tmp/rocketmq-learning", name);
            builder.append("--- ").append(name).append(" ---\n");
            if (!Files.isRegularFile(file)) {
                continue;
            }
            try {
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                int from = Math.max(0, lines.size() - 40);
                lines.subList(from, lines.size()).forEach(line -> builder.append(line).append('\n'));
            } catch (IOException ex) {
                builder.append(ex.getMessage()).append('\n');
            }
        }
        return builder.toString();
    }

    private static void createTopics(List<String> topics) {
        DefaultMQProducer producer = new DefaultMQProducer("rmq124-topic-init");
        producer.setNamesrvAddr("127.0.0.1:9876");
        producer.setVipChannelEnabled(false);
        producer.setSendMsgTimeout(5000);
        try {
            producer.start();
            for (String topic : topics) {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                MQClientException last = null;
                while (System.nanoTime() < deadline) {
                    try {
                        producer.createTopic("TBW102", topic, 4, null);
                        last = null;
                        break;
                    } catch (MQClientException ex) {
                        last = ex;
                        Thread.sleep(500);
                    }
                }
                if (last != null) {
                    throw last;
                }
            }
        } catch (Exception ex) {
            throw new IllegalStateException("预创建 Topic 失败", ex);
        } finally {
            producer.shutdown();
        }
    }

    private static String brokerConf() {
        return """
                brokerClusterName=DefaultCluster
                brokerName=broker-a
                brokerId=0
                deleteWhen=04
                fileReservedTime=48
                brokerRole=ASYNC_MASTER
                flushDiskType=ASYNC_FLUSH
                brokerIP1=127.0.0.1
                listenPort=10911
                autoCreateTopicEnable=true
                autoCreateSubscriptionGroup=true
                enablePropertyFilter=true
                traceTopicEnable=true
                transactionTimeOut=3000
                transactionCheckInterval=3000
                aclEnable=false
                transientStorePoolEnable=false
                diskMaxUsedSpaceRatio=95
                storePathRootDir=/tmp/rocketmq-learning/store
                storePathCommitLog=/tmp/rocketmq-learning/store/commitlog
                """;
    }
}
