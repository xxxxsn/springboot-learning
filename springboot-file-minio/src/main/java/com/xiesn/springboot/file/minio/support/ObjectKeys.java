package com.xiesn.springboot.file.minio.support;

import com.xiesn.springboot.file.minio.error.MinioDemoErrorCode;
import com.xiesn.springboot.file.minio.error.MinioDemoException;

/**
 * 对象键校验。
 * <p>
 * 易误解：键里的 {@code /} 只是前缀，不是本机目录，{@code docs/a.txt} 合法。
 * {@code ..} 仍拒绝，避免后面有人把对象键当成相对路径拼到磁盘上。
 * 这和 #165 不同：那边的原始文件名完全不允许分隔符，因为本地文件名不需要「目录」。
 * </p>
 */
public final class ObjectKeys {

    private ObjectKeys() {
    }

    /**
     * 拒绝空键、绝对形式、Windows 分隔符、空段、{@code .} 和 {@code ..}。
     *
     * @param objectKey 调用方传来的键
     * @return 去掉首尾空白后的键
     */
    public static String check(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new MinioDemoException(MinioDemoErrorCode.ILLEGAL_KEY, "对象键为空");
        }
        String key = objectKey.trim();
        if (key.startsWith("/") || key.contains("\\") || key.indexOf('\0') >= 0) {
            throw new MinioDemoException(MinioDemoErrorCode.ILLEGAL_KEY, "对象键不能以 / 开头，也不能包含反斜杠");
        }
        if (key.length() > 512) {
            throw new MinioDemoException(MinioDemoErrorCode.ILLEGAL_KEY, "对象键过长");
        }
        for (int i = 0; i < key.length(); i++) {
            if (Character.isISOControl(key.charAt(i))) {
                throw new MinioDemoException(MinioDemoErrorCode.ILLEGAL_KEY, "对象键含控制字符");
            }
        }
        for (String segment : key.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                throw new MinioDemoException(MinioDemoErrorCode.ILLEGAL_KEY, "对象键含有空段或 .. : " + key);
            }
        }
        return key;
    }
}
