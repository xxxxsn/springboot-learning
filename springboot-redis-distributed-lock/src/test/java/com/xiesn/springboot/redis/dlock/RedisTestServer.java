package com.xiesn.springboot.redis.dlock;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 测试用的真实 redis-server。看门狗和令牌校验都要打到真 Redis 上，内存假客户端对不上过期时间。
 * 不复用 6379，避免把别的模块的 key 删掉。
 */
final class RedisTestServer {

    private static final Object LOCK = new Object();
    private static Process process;
    private static int port = -1;

    private RedisTestServer() {
    }

    /**
     * @return 已能 PING 的端口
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

    private static void start() {
        try {
            int candidate = freePort();
            Path dir = Files.createDirectories(Path.of("/tmp/redis-dlock-" + candidate));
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
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                if (process != null && process.isAlive()) {
                    process.destroy();
                }
            }, "redis-dlock-stop"));
            long deadline = System.nanoTime() + 10_000_000_000L;
            while (System.nanoTime() < deadline) {
                if (!process.isAlive()) {
                    throw new IllegalStateException("redis-server 已退出:\n" + Files.readString(log));
                }
                if (ping(candidate)) {
                    port = candidate;
                    return;
                }
                Thread.sleep(100L);
            }
            throw new IllegalStateException("10 秒内 Redis 没有 PONG:\n" + Files.readString(log));
        } catch (IOException ex) {
            throw new IllegalStateException("无法启动 redis-server。请先安装 Redis。", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待 Redis 时被中断", ex);
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket()) {
            socket.bind(new InetSocketAddress("127.0.0.1", 0));
            return socket.getLocalPort();
        }
    }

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
}
