package io.docrefinery.adapters.pdf;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.OptionalInt;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;

/**
 * 讀取 PDF 總頁數，供分批解析決定頁範圍。
 */
public final class PdfPageCounter {

    /** PDF 檔頭。 */
    private static final byte[] PDF_MAGIC = "%PDF".getBytes(StandardCharsets.US_ASCII);

    private PdfPageCounter() {
    }

    /**
     * 回傳頁數。非 PDF、損毀或加密無法開啟時回傳 empty，呼叫端應改為整份一次解析，
     * 由解析引擎回報真正的錯誤（這裡不丟例外，避免把引擎能處理的檔案擋掉）。
     *
     * @param content 檔案內容
     */
    public static OptionalInt count(byte[] content) {
        if (!isPdf(content)) {
            return OptionalInt.empty();
        }
        // PDFBox 3.x 以 Loader 載入（舊版 PDDocument.load 已移除）
        try (PDDocument doc = Loader.loadPDF(content)) {
            return OptionalInt.of(doc.getNumberOfPages());
        } catch (IOException e) {
            return OptionalInt.empty();
        }
    }

    /** 依檔頭判斷是否為 PDF。 */
    public static boolean isPdf(byte[] content) {
        if (content == null || content.length < PDF_MAGIC.length) {
            return false;
        }
        for (int i = 0; i < PDF_MAGIC.length; i++) {
            if (content[i] != PDF_MAGIC[i]) {
                return false;
            }
        }
        return true;
    }
}
