package com.xiesn.springboot.redis.lua;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 测试用的真实 redis-server。不使用内存假客户端，脚本、SHA 和 NOSCRIPT 都要在真 Redis 上才有意义。
 * 和手动启动的 6379 分开，避免测试里的 SCRIPT FLUSH 清掉别人的脚本缓存。
 */
final class RedisTestServer {

    private static final Object LOCK = new Object();
    private static Process process;
    private static int port = -1;

    private RedisTestServer() {
    }

    /**
     * 返回已经能 PING 通的端口。同一 JVM 里复用这一个进程。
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
     * 写一份只监听本机、不落盘的配置并等待 PONG。
     */
    private static void start() {
        try {
            int candidate = freePort();
            Path dir = Files.createDirectories(Path.of("/tmp/redis-lua-" + candidate));
            Path conf = dir.resolve("redis.conf");
            Path log = dir.resolve("redis.log");
            Files.writeString(conf, """
                    bind 127.0.0.1
                    port %d
                    protected-mode yes
                    daemonize no
                    appendonly no
                    save ""
                    dir %s
                    logfile %s
                    loglevel warning
                    """.formatted(candidate, dir, log));
            ProcessBuilder builder = new ProcessBuilder("redis-server", conf.toString());
            builder.redirectErrorStream(true);
            builder.redirectOutput(dir.resolve("stdout.log").toFile());
            process = builder.start();
            Runtime.getRuntime().addShutdownHook(new Thread(RedisTestServer::stop, "redis-lua-stop"));
            waitUntilPing(candidate, log);
            port = candidate;
        } catch (IOException ex) {
            throw new IllegalStateException("无法启动 redis-server。请先安装 Redis，例如 apt install redis-server。", ex);
        }
    }

    /**
     * 进程退出时停掉测试 Redis。
     */
    private static void stop() {
        Process current = process;
        if (current != null && current.isAlive()) {
            current.destroy();
        }
    }

    /**
     * @return 当前空闲端口
     * @throws IOException 打不开临时套接字
     */
    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket()) {
            socket.bind(new InetSocketAddress("127.0.0.1", 0));
            return socket.getLocalPort();
        }
    }

    /**
     * @param redisPort 端口
     * @param log       Redis 日志，失败时带出来
     * @throws IOException 读日志失败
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
     * @param redisPort 端口
     * @return 收到 +PONG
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
     * @param log 日志路径
     * @return 日志文本
     * @throws IOException 读失败
     */
    private static String readLog(Path log) throws IOException {
        if (!Files.exists(log)) {
            return "(没有日志文件)";
        }
        return Files.readString(log);
    }
}
