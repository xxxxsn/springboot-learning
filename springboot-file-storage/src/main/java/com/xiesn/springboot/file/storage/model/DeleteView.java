package com.xiesn.springboot.file.storage.model;

/**
 * 删除结果。
 *
 * @param existedBefore 记录里原先有没有这个 URL
 * @param deleted       框架返回的删除结果。记录不存在时为 false，不会去删别的平台上的同名文件
 */
public record DeleteView(boolean existedBefore, boolean deleted) {
}
