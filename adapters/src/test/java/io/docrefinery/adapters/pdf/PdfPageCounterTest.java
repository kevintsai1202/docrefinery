package io.docrefinery.adapters.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;

/**
 * PDF 頁數讀取（決定分批解析的頁範圍）。
 */
class PdfPageCounterTest {

    @Test
    void countsPagesOfPdf() throws IOException {
        assertThat(PdfPageCounter.count(pdfWithPages(3))).hasValue(3);
    }

    /** 非 PDF（例如 DOCX）回傳 empty，由呼叫端整份一次解析。 */
    @Test
    void nonPdfIsEmpty() {
        assertThat(PdfPageCounter.count("PK\u0003\u0004 docx".getBytes(StandardCharsets.ISO_8859_1))).isEmpty();
    }

    /** 檔頭像 PDF 但內容損毀：回傳 empty，不丟例外；交給引擎回報真正的錯誤。 */
    @Test
    void corruptPdfIsEmpty() {
        assertThat(PdfPageCounter.count("%PDF-1.7 garbage".getBytes(StandardCharsets.US_ASCII))).isEmpty();
    }

    @Test
    void emptyInputIsEmpty() {
        assertThat(PdfPageCounter.count(new byte[0])).isEmpty();
    }

    /** 產生指定頁數的空白 PDF。 */
    static byte[] pdfWithPages(int pages) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                doc.addPage(new PDPage());
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
