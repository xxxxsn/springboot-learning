package com.xiesn.springboot.web.repeatsubmit.support;

import com.xiesn.springboot.common.util.StringUtils;
import jakarta.servlet.http.HttpServletRequest;

/**
 * 从请求里取出操作者。空白头归到 anonymous，避免「不带头就能绕过防重」。
 */
public final class Operators {

    private static final int MAX = 128;

    private Operators() {
    }

    /**
     * 读取并截断用户头。
     *
     * @param request 当前请求
     * @return 操作者
     */
    public static String resolve(HttpServletRequest request) {
        String raw = request.getHeader(RepeatHeaders.USER);
        if (!StringUtils.hasText(raw)) {
            return "anonymous";
        }
        String cleaned = raw.trim().replace("\r", "").replace("\n", "");
        if (cleaned.length() <= MAX) {
            return cleaned;
        }
        return cleaned.substring(0, MAX);
    }
}
