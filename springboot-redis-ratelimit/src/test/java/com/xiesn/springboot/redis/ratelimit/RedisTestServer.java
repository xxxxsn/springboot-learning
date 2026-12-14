package com.xiesn.springboot.redis.ratelimit;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 给测试拉起一个真实的 {@code redis-server}。没有这个二进制就失败，不用内存假客户端冒充 Redis。
 */
final class RedisTestServer {

    private static final Object LOCK = new Object();
    private static Process process;
    private static int port = -1;

    private RedisTestServer() {
    }

    /**
     * 返回已能 PING 通的端口。同一 JVM 里复用同一个进程。
     *
     * @return 端口
     */
    static int port() {
        synchronized (LOCK) {
            if (process != null && process.isAlive() && port > 0) {
                return port;
            }
            start();
            return port;
        }
    }

    /**
     * 写一份临时配置并等待 PING。
     */
    private static void start() {
        try {
            int candidate = freePort();
            Path dir = Files.createDirectories(Path.of("/tmp/redis-ratelimit-" + candidate));
            Path conf = dir.resolve("redis.conf");
            Path log = dir.resolve("redis.log");
            Files.writeString(conf, config(candidate, dir, log));
            ProcessBuilder builder = new ProcessBuilder("redis-server", conf.toString());
            builder.redirectErrorStream(true);
            builder.redirectOutput(dir.resolve("stdout.log").toFile());
            process = builder.start();
            Runtime.getRuntime().addShutdownHook(new Thread(RedisTestServer::stop, "redis-ratelimit-stop"));
            waitUntilPing(candidate, log);
            port = candidate;
        } catch (IOException ex) {
            throw new IllegalStateException(
                    "无法启动 redis-server。请先安装 Redis（例如 apt install redis-server），测试不会用假实现蒙混通过。",
                    ex);
        }
    }

    /**
     * 停掉测试用的 Redis。
     */
    private static void stop() {
        Process current = process;
        if (current != null && current.isAlive()) {
            current.destroy();
        }
    }

    /**
     * 生成只监听本机、不落盘的配置。
     *
     * @param redisPort 端口
     * @param dir       工作目录
     * @param log       日志文件
     * @return 配置正文
     */
    private static String config(int redisPort, Path dir, Path log) {
        return """
                bind 127.0.0.1
                port %d
                protected-mode yes
                daemonize no
                appendonly no
                save ""
                dir %s
                logfile %s
                loglevel warning
                """.formatted(redisPort, dir, log);
    }

    /**
     * 找一个当前空闲的端口。
     *
     * @return 端口
     * @throws IOException 打不开临时套接字时
     */
    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket()) {
            socket.bind(new InetSocketAddress("127.0.0.1", 0));
            return socket.getLocalPort();
        }
    }

    /**
     * 轮询 PING，进程提前退出就把日志带出来。
     *
     * @param redisPort 端口
     * @param log       Redis 日志
     * @throws IOException 读日志失败时
     */
    private static void waitUntilPing(int redisPort, Path log) throws IOException {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (System.nanoTime() < deadline) {
            if (process != null && !process.isAlive()) {
                throw new IllegalStateException("redis-server 已退出:\n" + readLog(log));
            }
            if (ping(redisPort)) {
                return;
            }
            try {
                Thread.sleep(100L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("等待 Redis 时被中断", ex);
            }
        }
        throw new IllegalStateException("10 秒内 Redis 没有 PONG:\n" + readLog(log));
    }

    /**
     * 发一次 PING。
     *
     * @param redisPort 端口
     * @return 收到 PONG 则为 true
     */
    private static boolean ping(int redisPort) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", redisPort), 200);
            socket.setSoTimeout(200);
            socket.getOutputStream().write("PING\r\n".getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            byte[] buf = socket.getInputStream().readNBytes(7);
            return new String(buf, StandardCharsets.US_ASCII).startsWith("+PONG");
        } catch (IOException ex) {
            return false;
        }
    }

    /**
     * 读取启动日志，方便失败时定位。
     *
     * @param log 日志路径
     * @return 日志文本
     * @throws IOException 读文件失败时
     */
    private static String readLog(Path log) throws IOException {
        if (!Files.exists(log)) {
            return "(没有日志文件)";
        }
        return Files.readString(log);
    }
}
