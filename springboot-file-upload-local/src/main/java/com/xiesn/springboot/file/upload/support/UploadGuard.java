package com.xiesn.springboot.file.upload.support;

import com.xiesn.springboot.file.upload.config.LocalUploadProperties;
import com.xiesn.springboot.file.upload.error.FileUploadErrorCode;
import com.xiesn.springboot.file.upload.error.FileUploadException;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 文件名、类型、魔数三道检查。
 * <p>
 * 演示的是「不能把客户端文件名拼进磁盘路径」之前，先把明显非法的名字拒绝掉。
 * 真正防目录穿越靠的是存储层只用 fileId；这里拒绝 {@code ../}，是为了让调用方立刻看到原因，
 * 而不是把恶意名字静默改掉。
 * </p>
 * <p>
 * 易误解：
 * </p>
 * <ul>
 *   <li>只看最后一个扩展名。{@code a.exe.txt} 会被当成 txt 放行，这是白名单的固有缺口。</li>
 *   <li>{@code image/jpg} 不是合法的 JPEG 类型，标准写法是 {@code image/jpeg}。</li>
 *   <li>浏览器有时带上 {@code C:\fakepath\a.txt}，这里直接拒绝，不帮它裁成 a.txt。</li>
 *   <li>字面量 {@code %2e%2e} 不会被再解码成 {@code ..}。检查的是已经解码的文件名。</li>
 * </ul>
 */
@Component
public class UploadGuard {

    private static final Set<String> RESERVED = Set.of(
            "CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9");

    /**
     * 扩展名对应的 Content-Type。{@code application/octet-stream} 表示浏览器没识别类型，
     * 这时改看魔数，而不是直接拒绝。
     */
    private static final Map<String, Set<String>> CONTENT_TYPES = Map.of(
            "txt", Set.of("text/plain", "application/octet-stream"),
            "png", Set.of("image/png", "application/octet-stream"),
            "jpg", Set.of("image/jpeg", "application/octet-stream"),
            "jpeg", Set.of("image/jpeg", "application/octet-stream"),
            "pdf", Set.of("application/pdf", "application/octet-stream"),
            "zip", Set.of("application/zip", "application/x-zip-compressed", "application/octet-stream"));

    private final LocalUploadProperties properties;

    /**
     * @param properties 扩展名白名单
     */
    public UploadGuard(LocalUploadProperties properties) {
        this.properties = properties;
    }

    /**
     * 检查原始文件名。通过后才允许写入元数据。
     * <p>触发拒绝的条件：空白、路径分隔符、{@code ..}、NUL、控制字符、Windows 保留名、
     * 不在允许字符集、没有扩展名、扩展名不在白名单。</p>
     *
     * @param filename 客户端原始文件名
     */
    public void checkFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            rejectName("文件名为空");
        }
        if (filename.indexOf('\0') >= 0) {
            rejectName("文件名含 NUL");
        }
        if (filename.indexOf('/') >= 0 || filename.indexOf('\\') >= 0) {
            rejectName("文件名不能包含路径分隔符: " + filename);
        }
        if (filename.contains("..") || ".".equals(filename)) {
            rejectName("文件名不能包含 .. : " + filename);
        }
        for (int i = 0; i < filename.length(); i++) {
            char ch = filename.charAt(i);
            if (Character.isISOControl(ch) || ch == ':' || ch == '"' || ch == ';' || ch == '<' || ch == '>') {
                rejectName("文件名含非法字符");
            }
        }
        if (filename.length() > 180) {
            rejectName("文件名过长");
        }
        if (!filename.chars().allMatch(UploadGuard::allowedChar)) {
            rejectName("文件名只允许字母、数字、空格、点、下划线和连字符");
        }
        String extension = extensionOf(filename);
        if (extension.isEmpty()) {
            rejectName("缺少扩展名");
        }
        String base = filename.substring(0, filename.length() - extension.length() - 1);
        if (base.isBlank() || RESERVED.contains(base.toUpperCase(Locale.ROOT))) {
            rejectName("文件名是保留名或没有主名: " + filename);
        }
        boolean allowed = properties.getAllowedExtensions().stream()
                .map(item -> item.toLowerCase(Locale.ROOT))
                .anyMatch(extension::equals);
        if (!allowed) {
            throw new FileUploadException(FileUploadErrorCode.TYPE_NOT_ALLOWED,
                    "扩展名不允许: " + extension);
        }
    }

    /**
     * 扩展名和 Content-Type 必须成对。比较前会去掉 {@code ;charset=...}。
     * <p>{@code a.txt} 配 {@code image/png} 会在这里失败，即使字节看起来像文本。
     * 分片初始化还没有正文，只能先做这一步；魔数留到合并。</p>
     *
     * @param filename    已通过 {@link #checkFilename(String)} 的文件名
     * @param contentType 请求声明的类型，不能为空
     */
    public void checkContentType(String filename, String contentType) {
        if (contentType == null || contentType.isBlank()) {
            throw new FileUploadException(FileUploadErrorCode.TYPE_NOT_ALLOWED, "缺少 Content-Type");
        }
        String extension = extensionOf(filename);
        String actual = contentType.toLowerCase(Locale.ROOT);
        int semi = actual.indexOf(';');
        if (semi >= 0) {
            actual = actual.substring(0, semi).trim();
        }
        Set<String> allowed = CONTENT_TYPES.getOrDefault(extension, Set.of());
        if (!allowed.contains(actual)) {
            throw new FileUploadException(FileUploadErrorCode.TYPE_NOT_ALLOWED,
                    "扩展名与 Content-Type 不一致: " + extension + " / " + contentType);
        }
    }

    /**
     * 对 png、jpg、jpeg、pdf、zip 核对文件头。txt 没有稳定魔数，只靠扩展名和 Content-Type。
     * <p>这一步发生在整文件已经到齐之后（简单上传或分片合并）。
     * 只改扩展名、正文仍是普通文本的 png，会在这里被拒绝。</p>
     *
     * @param filename 文件名
     * @param body     完整内容
     */
    public void checkMagic(String filename, byte[] body) {
        String extension = extensionOf(filename);
        boolean ok = switch (extension) {
            case "png" -> startsWith(body, new byte[]{
                    (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
            case "jpg", "jpeg" -> startsWith(body, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});
            case "pdf" -> startsWith(body, new byte[]{'%', 'P', 'D', 'F'});
            case "zip" -> body.length >= 3
                    && body[0] == 'P' && body[1] == 'K'
                    && (body[2] == 0x03 || body[2] == 0x05 || body[2] == 0x07);
            default -> true;
        };
        if (!ok) {
            throw new FileUploadException(FileUploadErrorCode.TYPE_NOT_ALLOWED,
                    "文件头与扩展名不符: " + extension);
        }
    }

    /**
     * fileId / uploadId 只能是 32 位十六进制。用这个挡掉 {@code ../} 一类的路径参数。
     *
     * @param id   路径参数
     * @param what 出错时称呼它是文件还是任务
     */
    public void checkId(String id, String what) {
        if (id == null || !id.matches("[0-9a-f]{32}")) {
            throw new FileUploadException(FileUploadErrorCode.NOT_FOUND, what + "不存在");
        }
    }

    /**
     * 取最后一个点之后的扩展名。没有点、或以点结尾，都视为没有扩展名。
     *
     * @param filename 文件名
     * @return 小写扩展名，可能为空串
     */
    public static String extensionOf(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot <= 0 || dot == filename.length() - 1) {
            return "";
        }
        return filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static boolean allowedChar(int codePoint) {
        return Character.isLetterOrDigit(codePoint) || codePoint == '.' || codePoint == '_'
                || codePoint == '-' || codePoint == ' ';
    }

    private static boolean startsWith(byte[] body, byte[] magic) {
        if (body.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if (body[i] != magic[i]) {
                return false;
            }
        }
        return true;
    }

    private static void rejectName(String message) {
        throw new FileUploadException(FileUploadErrorCode.ILLEGAL_NAME, message);
    }
}
