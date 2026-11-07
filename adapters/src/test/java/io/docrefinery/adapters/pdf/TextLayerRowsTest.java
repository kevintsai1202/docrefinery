package io.docrefinery.adapters.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

/**
 * 依文字層座標還原逐列清單：專利「引用文獻」被引擎逐欄讀出（專利號全部在前、日期在後），還原成一列一筆。
 */
class TextLayerRowsTest {

    /** 每列：專利號、類別、日期、姓名。 */
    private static final String[][] ROWS = {
            {"3,210,578", "A", "10/1965", "Sherer"},
            {"3,219,533", "A", "11/1965", "Mullins"},
            {"3,260,656", "A", "7/1966", "Ross, Jr."},
            {"3,282,875", "A", "11/1966", "Connolly et al."},
            {"3,304,413", "A", "2/1967", "Lehmann et al."},
            {"3,310,606", "A", "3/1967", "Fritz"},
    };
    /** 各欄的 x 位置（點）。 */
    private static final float[] XS = {40, 110, 140, 190};

    /** 對齊一致的清單 → 表格，每列四格。 */
    @Test
    void columnWiseListBecomesTable() throws Exception {
        UnifiedDoc doc = doc(paragraph(engineText()));

        Block out = TextLayerRows.restore(pdf(), doc, Set.of(1)).pages().getFirst().blocks().getFirst();

        assertThat(out).isInstanceOf(TableBlock.class);
        TableBlock table = (TableBlock) out;
        assertThat(table.numRows()).isEqualTo(ROWS.length);
        assertThat(table.numCols()).isEqualTo(4);
        assertThat(table.grid()[0]).containsExactly("3,210,578", "A", "10/1965", "Sherer");
        assertThat(table.grid()[3]).containsExactly("3,282,875", "A", "11/1966", "Connolly et al.");
    }

    /** 引擎文字與文字層對不上（例如 bbox 錯位）：不動。 */
    @Test
    void mismatchedTextIsLeftAlone() throws Exception {
        TextBlock block = paragraph("completely different paragraph text that is not the list at all");
        UnifiedDoc doc = doc(block);

        assertThat(TextLayerRows.restore(pdf(), doc, Set.of(1)).pages().getFirst().blocks().getFirst())
                .isEqualTo(block);
    }

    /** 不在處理頁範圍：不動。 */
    @Test
    void pagesOutsideSetAreUntouched() throws Exception {
        TextBlock block = paragraph(engineText());
        assertThat(TextLayerRows.restore(pdf(), doc(block), Set.of(2)).pages().getFirst().blocks().getFirst())
                .isEqualTo(block);
    }

    /** 引擎已依列順序讀出（一般內文）：不動。 */
    @Test
    void textAlreadyInRowOrderIsLeftAlone() throws Exception {
        StringBuilder rowOrder = new StringBuilder();
        for (String[] row : ROWS) {
            rowOrder.append(String.join(" ", row)).append(' ');
        }
        TextBlock block = paragraph(rowOrder.toString().strip());

        assertThat(TextLayerRows.restore(pdf(), doc(block), Set.of(1)).pages().getFirst().blocks().getFirst())
                .isEqualTo(block);
    }

    /** 同序判斷容忍個別字元差異（彎引號、斷字），逐欄讀出則判為不同序。 */
    @Test
    void sameOrderToleratesCharacterDifferences() {
        assertThat(TextLayerRows.sameOrder("The patient’s comfort and the range of activities that can be",
                "The patient's comfort and the range of activities that can be")).isTrue();
        assertThat(TextLayerRows.sameOrder("3,210,578 A 10/1965 Sherer 3,219,533 A 11/1965 Mullins",
                "3,210,578 3,219,533 A A 10/1965 11/1965 Sherer Mullins")).isFalse();
    }

    @Test
    void similarityIgnoresOrderAndWhitespace() {
        assertThat(TextLayerRows.similarity("ab c", "c ba")).isEqualTo(1.0);
        assertThat(TextLayerRows.similarity("aaaa", "bbbb")).isZero();
    }

    /** 引擎的逐欄讀法：先全部專利號，再類別、日期、姓名。 */
    private static String engineText() {
        StringBuilder sb = new StringBuilder();
        for (int c = 0; c < 4; c++) {
            for (String[] row : ROWS) {
                sb.append(row[c]).append(' ');
            }
        }
        return sb.toString().strip();
    }

    private static TextBlock paragraph(String text) {
        // 清單位於頁面上方：y 約 700～640 點（頁高 792）
        return new TextBlock("#/texts/1", 1, new BBox(0.05, 0.08, 0.6, 0.2), false, TextRole.PARAGRAPH, text, null);
    }

    private static UnifiedDoc doc(TextBlock block) {
        return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "p.pdf", "sha", new EngineInfo("t", "1"),
                Instant.EPOCH, List.of(new Page(1, 612.0, 792.0, List.of(block))));
    }

    /** 一頁清單 PDF：每格各自定位輸出，欄間留寬空白。 */
    private static byte[] pdf() throws Exception {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            d.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                PDType1Font font = new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN);
                for (int r = 0; r < ROWS.length; r++) {
                    for (int c = 0; c < 4; c++) {
                        cs.beginText();
                        cs.setFont(font, 8);
                        cs.newLineAtOffset(XS[c], 720 - r * 10);
                        cs.showText(ROWS[r][c]);
                        cs.endText();
                    }
                }
            }
            d.save(out);
            return out.toByteArray();
        }
    }
}
