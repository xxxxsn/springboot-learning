package com.xiesn.springboot.zklock.web;

import com.xiesn.springboot.zklock.lock.ZkLockKind;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 进入一次临界区。{@code holdMs} 有上限，避免演示接口把锁一直占着。
 *
 * @param kind     配方
 * @param resource 业务资源名
 * @param holder   调用方标识
 * @param waitMs   最长等待
 * @param holdMs   拿到后停留多久
 * @param reenter  是否对同一把锁对象再获取一次
 */
public record CriticalRequest(
        @NotNull(message = "不能为空") ZkLockKind kind,
        @NotBlank(message = "不能为空")
        @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._-]{0,63}", message = "只允许字母数字和 . _ -")
        String resource,
        @NotBlank(message = "不能为空")
        @Size(max = 64, message = "最长 64")
        String holder,
        @Min(value = 0, message = "不能为负")
        @Max(value = 10_000, message = "最长 10000 毫秒")
        long waitMs,
        @Min(value = 0, message = "不能为负")
        @Max(value = 2_000, message = "最长 2000 毫秒")
        long holdMs,
        boolean reenter
) {
}
