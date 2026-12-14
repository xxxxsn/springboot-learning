package com.xiesn.springboot.file.storage.support;

import com.xiesn.springboot.file.storage.error.StorageDemoErrorCode;
import com.xiesn.springboot.file.storage.error.StorageDemoException;

import java.util.Locale;
import java.util.Set;

/**
 * 在进入 x-file-storage 之前检查文件名和相对路径。
 * <p>
 * 库默认会生成随机保存名，原始文件名里的 {@code ../} 通常进不了磁盘路径。
 * 这里仍然拒绝，是为了让调用方看到原因。一旦使用 {@code setSaveFilename}，保存名就会原样进路径，
 * 所以指定保存名时检查更不能省。
 * </p>
 * <p>
 * 易误解：扩展名白名单是本模块加的。x-file-storage 默认不看后缀，{@code .exe} 也能存。
 * 类型和魔数的对照在 #165，这里不重复做魔数。
 * </p>
 */
public final class StorageNames {

    private static final Set<String> EXTENSIONS = Set.of("txt", "png", "jpg", "jpeg", "pdf", "zip");

    private StorageNames() {
    }

    /**
     * 原始文件名只允许单段，不能带目录。
     *
     * @param filename 客户端原始文件名
     */
    public static void checkOriginalFilename(String filename) {
        checkSingleSegment(filename, "原始文件名");
        checkExtension(filename);
    }

    /**
     * {@code setSaveFilename} 的值会成为磁盘上的文件名，不能含分隔符或 {@code ..}。
     *
     * @param saveFilename 调用方指定的保存名
     */
    public static void checkSaveFilename(String saveFilename) {
        checkSingleSegment(saveFilename, "保存文件名");
        checkExtension(saveFilename);
    }

    /**
     * 相对目录。空则调用方会用 {@code demo/}。非空必须以 / 结尾，且不能跳出存储根。
     *
     * @param path 传给 {@code setPath} 的相对路径
     */
    public static void checkRelativePath(String path) {
        if (path == null || path.isBlank()) {
            return;
        }
        if (path.startsWith("/") || path.contains("\\") || path.contains("..") || path.indexOf('\0') >= 0) {
            throw new StorageDemoException(StorageDemoErrorCode.ILLEGAL_PATH, "保存路径不能是绝对路径或包含 ..");
        }
        if (!path.endsWith("/")) {
            throw new StorageDemoException(StorageDemoErrorCode.ILLEGAL_PATH,
                    "保存路径要以 / 结尾，它是目录前缀不是文件名");
        }
    }

    private static void checkSingleSegment(String name, String what) {
        if (name == null || name.isBlank()) {
            throw new StorageDemoException(StorageDemoErrorCode.ILLEGAL_NAME, what + "为空");
        }
        if (name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.contains("..") || name.indexOf('\0') >= 0) {
            throw new StorageDemoException(StorageDemoErrorCode.ILLEGAL_NAME, what + "不能包含路径: " + name);
        }
        if (name.length() > 180) {
            throw new StorageDemoException(StorageDemoErrorCode.ILLEGAL_NAME, what + "过长");
        }
    }

    private static void checkExtension(String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) {
            throw new StorageDemoException(StorageDemoErrorCode.TYPE_NOT_ALLOWED, "缺少扩展名");
        }
        String extension = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!EXTENSIONS.contains(extension)) {
            throw new StorageDemoException(StorageDemoErrorCode.TYPE_NOT_ALLOWED, "扩展名不允许: " + extension);
        }
    }
}
