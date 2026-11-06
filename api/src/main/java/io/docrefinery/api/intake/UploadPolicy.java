package io.docrefinery.api.intake;

import io.docrefinery.adapters.pdf.PdfPageCounter;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import org.springframework.util.unit.DataSize;

/**
 * 上傳檢查：依檔案內容判斷格式（不信任副檔名與用戶端 Content-Type），副檔名須與內容一致，並依格式限制大小。
 *
 * <p>支援格式依 docling-serve 1.38.2 實測（2026-11-06）：PDF 分批解析；DOCX、PPTX、XLSX、圖片整份一次解析，
 * 不需先轉 PDF。舊版 Office（.doc／.xls／.ppt，OLE2 格式）未驗證，一律請使用者另存新版格式。
 *
 * <p>副檔名必須與內容一致：解析引擎依副檔名選擇處理方式，不符時拒絕，不默默改名。
 * Spring 的 {@code spring.servlet.multipart.max-file-size} 是整體上限，須不小於這裡最大的單一格式上限。
 */
public final class UploadPolicy {

    /** 支援的格式。 */
    public enum Kind {
        PDF("application/pdf", Set.of("pdf")),
        DOCX("application/vnd.openxmlformats-officedocument.wordprocessingml.document", Set.of("docx")),
        PPTX("application/vnd.openxmlformats-officedocument.presentationml.presentation", Set.of("pptx")),
        XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", Set.of("xlsx")),
        PNG("image/png", Set.of("png")),
        JPEG("image/jpeg", Set.of("jpg", "jpeg")),
        TIFF("image/tiff", Set.of("tif", "tiff")),
        BMP("image/bmp", Set.of("bmp")),
        WEBP("image/webp", Set.of("webp"));

        /** 存檔與回應用的 MIME。 */
        private final String contentType;
        /** 允許的副檔名（小寫）。 */
        private final Set<String> extensions;

        Kind(String contentType, Set<String> extensions) {
            this.contentType = contentType;
            this.extensions = extensions;
        }

        boolean isOffice() {
            return this == DOCX || this == PPTX || this == XLSX;
        }
    }

    /**
     * 通過檢查的檔案。
     *
     * @param kind        判斷出的格式
     * @param contentType 依內容決定的 MIME（取代用戶端送的 Content-Type）
     */
    public record Accepted(Kind kind, String contentType) {
    }

    /** 不支援的格式或副檔名不符（對應 HTTP 415）。 */
    public static class UnsupportedUploadException extends RuntimeException {
        public UnsupportedUploadException(String message) {
            super(message);
        }
    }

    /** 超過該格式的大小上限（對應 HTTP 413）。 */
    public static class UploadTooLargeException extends RuntimeException {
        public UploadTooLargeException(String message) {
            super(message);
        }
    }

    /** 支援格式的說明，放在錯誤訊息中。 */
    static final String SUPPORTED = "支援 PDF、DOCX、PPTX、XLSX 與圖片（PNG、JPEG、TIFF、BMP、WEBP）";

    private final DataSize maxPdf;
    private final DataSize maxOffice;
    private final DataSize maxImage;

    /**
     * @param maxPdf    PDF 上限（分批解析，可較大）
     * @param maxOffice Office 檔上限（整份一次解析，過大會超過引擎處理時限）
     * @param maxImage  圖片上限
     */
    public UploadPolicy(DataSize maxPdf, DataSize maxOffice, DataSize maxImage) {
        this.maxPdf = maxPdf;
        this.maxOffice = maxOffice;
        this.maxImage = maxImage;
    }

    /**
     * 檢查上傳檔。
     *
     * @throws UnsupportedUploadException 格式不支援或副檔名與內容不符
     * @throws UploadTooLargeException    超過該格式的大小上限
     */
    public Accepted check(String fileName, byte[] content) {
        Kind kind = detect(content);
        String ext = extensionOf(fileName);
        if (!kind.extensions.contains(ext)) {
            throw new UnsupportedUploadException("副檔名與檔案內容不符：內容是 " + kind.name()
                    + "，副檔名應為 ." + String.join("／.", kind.extensions) + "（目前：" + (ext.isEmpty() ? "無" : "." + ext) + "）");
        }
        DataSize limit = kind == Kind.PDF ? maxPdf : kind.isOffice() ? maxOffice : maxImage;
        if (content.length > limit.toBytes()) {
            throw new UploadTooLargeException(kind.name() + " 檔案上限為 " + format(limit) + "，此檔 "
                    + format(DataSize.ofBytes(content.length)));
        }
        return new Accepted(kind, kind.contentType);
    }

    /** 依內容的特徵位元組判斷格式。 */
    static Kind detect(byte[] b) {
        if (PdfPageCounter.isPdf(b)) {
            return Kind.PDF;
        }
        if (startsWith(b, 0x50, 0x4B, 0x03, 0x04)) {
            return detectOoxml(b);
        }
        if (startsWith(b, 0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1)) {
            throw new UnsupportedUploadException("舊版 Office 格式（.doc／.xls／.ppt）不支援，請另存為 .docx／.xlsx／.pptx 後再上傳");
        }
        if (startsWith(b, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A)) {
            return Kind.PNG;
        }
        if (startsWith(b, 0xFF, 0xD8, 0xFF)) {
            return Kind.JPEG;
        }
        if (startsWith(b, 'I', 'I', 0x2A, 0x00) || startsWith(b, 'M', 'M', 0x00, 0x2A)) {
            return Kind.TIFF;
        }
        if (startsWith(b, 'B', 'M')) {
            return Kind.BMP;
        }
        if (b.length >= 12 && startsWith(b, 'R', 'I', 'F', 'F') && b[8] == 'W' && b[9] == 'E' && b[10] == 'B'
                && b[11] == 'P') {
            return Kind.WEBP;
        }
        throw new UnsupportedUploadException("無法辨識的檔案格式。" + SUPPORTED);
    }

    /**
     * OOXML 是 zip：依內含的主檔名判斷種類。zip 內的檔名以明碼存放，直接搜尋位元組即可，不必解壓。
     */
    private static Kind detectOoxml(byte[] b) {
        if (contains(b, "[Content_Types].xml")) {
            if (contains(b, "word/document.xml")) {
                return Kind.DOCX;
            }
            if (contains(b, "ppt/presentation.xml")) {
                return Kind.PPTX;
            }
            if (contains(b, "xl/workbook.xml")) {
                return Kind.XLSX;
            }
        }
        throw new UnsupportedUploadException("壓縮檔不是 Office 文件。" + SUPPORTED);
    }

    private static boolean startsWith(byte[] b, int... prefix) {
        if (b == null || b.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if ((b[i] & 0xFF) != (prefix[i] & 0xFF)) {
                return false;
            }
        }
        return true;
    }

    /** 位元組中是否含有指定 ASCII 字串。 */
    private static boolean contains(byte[] b, String text) {
        byte[] needle = text.getBytes(StandardCharsets.US_ASCII);
        outer:
        for (int i = 0; i <= b.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (b[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static String extensionOf(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        return dot < 0 || dot == fileName.length() - 1 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** 以 KB／MB 表示大小。 */
    private static String format(DataSize size) {
        long bytes = size.toBytes();
        if (bytes >= 1024 * 1024 && bytes % (1024 * 1024) == 0) {
            return bytes / (1024 * 1024) + "MB";
        }
        if (bytes >= 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1fMB", bytes / 1024.0 / 1024.0);
        }
        if (bytes >= 1024) {
            return bytes % 1024 == 0 ? bytes / 1024 + "KB" : String.format(Locale.ROOT, "%.1fKB", bytes / 1024.0);
        }
        return bytes + "B";
    }
}
