package com.xiesn.springboot.file.minio.model;

/**
 * 删除结果。
 * <p>
 * 易误解：S3 的 DeleteObject 对不存在的键也返回成功。{@code existedBefore=false} 仍表示这次调用没报错。
 * 不要用删除的 HTTP 状态判断对象原先在不在，要先 stat。
 * </p>
 *
 * @param objectKey     对象键
 * @param existedBefore 调用删除之前 stat 是否看得到
 * @param removed       SDK 调用是否没有抛错。幂等成功时也是 true
 */
public record DeleteResult(String objectKey, boolean existedBefore, boolean removed) {
}
