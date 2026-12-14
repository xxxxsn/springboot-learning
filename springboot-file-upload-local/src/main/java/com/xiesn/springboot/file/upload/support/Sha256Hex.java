package com.xiesn.springboot.file.upload.support;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * SHA-256 的小写十六进制。秒传和合并校验都用这一份，避免两处算法或大小写不一致。
 * <p>
 * 易误解：客户端声明的哈希只是「它声称的内容」。服务端在合并或简单上传时会自己再算一遍，
 * 声明值对不上就拒绝，不能因为哈希字符串格式合法就相信文件内容。
 * </p>
 */
public final class Sha256Hex {

    private Sha256Hex() {
    }

    /**
     * 计算整段字节的 SHA-256。
     *
     * @param data 文件或分片拼好后的内容，允许空数组（空文件会在业务层先被拒绝）
     * @return 64 位小写十六进制
     */
    public static String of(byte[] data) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JDK 必须提供 SHA-256", ex);
        }
    }

    /**
     * 把客户端传来的哈希规范成小写，并拒绝不是 64 位十六进制的值。
     *
     * @param raw 客户端声明的哈希
     * @return 小写哈希
     */
    public static String normalize(String raw) {
        if (raw == null || !raw.matches("[0-9a-fA-F]{64}")) {
            throw new IllegalArgumentException("sha256 必须是 64 位十六进制");
        }
        return raw.toLowerCase();
    }
}
