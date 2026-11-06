package io.docrefinery.adapters.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

/**
 * 掃描頁偵測：沒有文字層的頁面才會由 OCR 產生文字。
 */
class ScannedPageDetectorTest {

    @Test
    void pagesWithoutTextLayerAreScanned() throws IOException {
        byte[] pdf = pdf(true, false, true);

        assertThat(ScannedPageDetector.scannedPages(pdf)).containsExactly(2);
    }

    @Test
    void nonPdfOrCorruptReturnsEmpty() {
        assertThat(ScannedPageDetector.scannedPages("not a pdf".getBytes())).isEmpty();
        assertThat(ScannedPageDetector.scannedPages("%PDF-1.7 broken".getBytes())).isEmpty();
    }

    /** 依序建立頁面：true＝有文字層，false＝空白頁（模擬掃描影像頁）。 */
    private static byte[] pdf(boolean... withText) throws IOException {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (boolean text : withText) {
                PDPage page = new PDPage();
                d.addPage(page);
                if (text) {
                    try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                        cs.beginText();
                        cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                        cs.newLineAtOffset(72, 700);
                        cs.showText("Manpower utilization survey report, table 1 and notes.");
                        cs.endText();
                    }
                }
            }
            d.save(out);
            return out.toByteArray();
        }
    }
}
