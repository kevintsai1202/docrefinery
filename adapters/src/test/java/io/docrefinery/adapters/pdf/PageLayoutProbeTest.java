package io.docrefinery.adapters.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.junit.jupiter.api.Test;

/**
 * 逐頁版面探測：文字層字數與影像覆蓋率，決定是否需要 OCR。
 * 全頁影像＋隱藏文字層（USPTO 專利那種掃描檔）用文字層即可，OCR 反而會把左右欄拼錯。
 */
class PageLayoutProbeTest {

    @Test
    void measuresTextAndFullPageImageCoverage() throws IOException {
        byte[] pdf = pdf(true, true, // 1：全頁影像＋隱藏文字層
                true, false,            // 2：只有全頁影像（掃描或圖式頁）
                false, true);           // 3：只有文字（原生 PDF）

        List<PageLayoutProbe.PageLayout> pages = PageLayoutProbe.probe(pdf);

        assertThat(pages).hasSize(3);
        assertThat(pages.get(0).imageCoverage()).isGreaterThan(0.9);
        assertThat(pages.get(0).textChars()).isGreaterThan(300);
        assertThat(pages.get(1).textChars()).isZero();
        assertThat(pages.get(2).imageCoverage()).isZero();
        // 只有「全頁影像且文字層足夠」才不必 OCR；原生 PDF 仍開 OCR（圖表內文字要辨識）
        assertThat(pages).extracting(p -> p.needsOcr(300)).containsExactly(false, true, true);
        assertThat(PageLayoutProbe.scannedPages(pages)).containsExactly(2);
    }

    @Test
    void nonPdfReturnsEmpty() {
        assertThat(PageLayoutProbe.probe("not a pdf".getBytes())).isEmpty();
    }

    /** 產生測試 PDF：每頁兩個旗標（是否畫全頁影像、是否有文字；有影像時文字為隱藏層）。 */
    private static byte[] pdf(boolean... flags) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            BufferedImage bi = new BufferedImage(200, 260, BufferedImage.TYPE_INT_RGB);
            PDImageXObject img = LosslessFactory.createFromImage(doc, bi);
            for (int i = 0; i < flags.length; i += 2) {
                PDPage page = new PDPage(PDRectangle.LETTER);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    if (flags[i]) {
                        cs.drawImage(img, 0, 0, page.getMediaBox().getWidth(), page.getMediaBox().getHeight());
                    }
                    if (flags[i + 1]) {
                        cs.beginText();
                        cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 8);
                        if (flags[i]) {
                            cs.setRenderingMode(RenderingMode.NEITHER);
                        }
                        cs.newLineAtOffset(20, 700);
                        cs.showText("The monitoring of glucose is particularly important to individuals. ".repeat(6));
                        cs.endText();
                    }
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
