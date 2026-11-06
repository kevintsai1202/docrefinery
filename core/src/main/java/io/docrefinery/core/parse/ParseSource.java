package io.docrefinery.core.parse;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * 待解析的原始檔案。
 *
 * @param fileName 原始檔名（引擎依副檔名判斷格式）
 * @param content  檔案內容
 */
public record ParseSource(String fileName, byte[] content) {

    public ParseSource {
        Objects.requireNonNull(fileName, "fileName");
        Objects.requireNonNull(content, "content");
    }

    /** 檔案內容的 SHA-256（小寫十六進位），與檔名無關；解析快取以此去重。 */
    public String sha256() {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 不支援 SHA-256", e);
        }
    }
}
