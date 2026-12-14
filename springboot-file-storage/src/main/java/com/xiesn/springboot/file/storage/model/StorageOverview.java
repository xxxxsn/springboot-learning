package com.xiesn.springboot.file.storage.model;

import java.util.List;

/**
 * 已启用的平台，以及 yml 里只作对照、没有启用的云平台字段。
 *
 * @param defaultPlatform     不指定 platform 时写入哪里
 * @param activePlatforms     enable-storage=true 且能在本机跑的平台
 * @param documentedButDisabled 配置形状在 yml 注释里、本模块没有连接的平台
 * @param cases               可运行对照
 */
public record StorageOverview(
        String defaultPlatform,
        List<String> activePlatforms,
        List<String> documentedButDisabled,
        List<String> cases
) {
}
