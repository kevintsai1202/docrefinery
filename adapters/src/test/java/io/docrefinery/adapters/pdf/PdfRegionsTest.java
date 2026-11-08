package io.docrefinery.adapters.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.BBox;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

/**
 * 依範圍讀 PDF：範圍內文字逐行、整頁文字、裁切圖長邊不超過上限。
 * 頁面上方一行標題（範圍外）、下方三列表格（範圍內）。
 */
class PdfRegionsTest {

    @Test
    void readsLinesInsideBoxAndWholePage() throws Exception {
        try (PdfRegions r = PdfRegions.open(pdf())) {
            // 表格在 y 約 0.2～0.3（LETTER 高 792 點：y=640～560）
            BBox table = new BBox(0.0, 0.17, 1.0, 0.32);

            assertThat(r.lines(1, table)).containsExactly("Total 6 488 5 540", "Male 3 100 2 900",
                    "Female 3 388 2 640");
            assertThat(r.pageLines(1)).first().isEqualTo("Table 4 Employment");
            assertThat(r.pageLines(1)).hasSize(4);
        }
    }

    @Test
    void cropIsLimitedToMaxSide() throws Exception {
        try (PdfRegions r = PdfRegions.open(pdf())) {
            byte[] png = r.cropPng(1, new BBox(0.0, 0.17, 1.0, 0.32), 800, 0.02);

            BufferedImage img = ImageIO.read(new ByteArrayInputStream(png));
            assertThat(Math.max(img.getWidth(), img.getHeight())).isLessThanOrEqualTo(800);
            assertThat(img.getWidth()).isGreaterThan(img.getHeight());
        }
    }

    private static byte[] pdf() throws Exception {
        List<String[]> rows = List.of(new String[] {"Total", "6 488", "5 540"},
                new String[] {"Male", "3 100", "2 900"}, new String[] {"Female", "3 388", "2 640"});
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            d.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                PDType1Font font = new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN);
                cs.beginText();
                cs.setFont(font, 12);
                cs.newLineAtOffset(40, 740);
                cs.showText("Table 4 Employment");
                cs.endText();
                float[] xs = {40, 200, 300};
                for (int r = 0; r < rows.size(); r++) {
                    for (int c = 0; c < 3; c++) {
                        cs.beginText();
                        cs.setFont(font, 10);
                        cs.newLineAtOffset(xs[c], 640 - r * 30);
                        cs.showText(rows.get(r)[c]);
                        cs.endText();
                    }
                }
            }
            d.save(out);
            return out.toByteArray();
        }
    }
}
