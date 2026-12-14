package com.xiesn.springboot.zklock.lock;

import com.xiesn.springboot.common.exception.BusinessException;

import java.util.regex.Pattern;

/**
 * 把调用方给的资源名收成安全的 ZK 节点名。不接受绝对路径、斜杠和空白。
 */
public final class ZkLockPaths {

    private static final Pattern RESOURCE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    /**
     * 工具类不允许实例化。
     */
    private ZkLockPaths() {
    }

    /**
     * 校验资源名。合法时原样返回，方便拼进路径。
     *
     * @param resource 调用方传入的业务资源，如订单号
     * @return 通过校验的资源名
     */
    public static String resource(String resource) {
        if (resource == null || !RESOURCE.matcher(resource).matches()) {
            throw new BusinessException(ZkLockErrorCode.BAD_RESOURCE,
                    "资源名只允许字母、数字和 . _ -，且必须以字母或数字开头");
        }
        return resource;
    }
}
