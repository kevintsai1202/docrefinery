package io.docrefinery.core.doc;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 分欄偵測：左右並排且垂直重疊才算多欄；跨欄區塊欄號為 0。
 */
class ColumnLayoutTest {

    /** 專利第 2 頁的形狀：左欄標題＋清單、右欄清單、頁首置中。 */
    @Test
    void detectsPatentTwoColumnPage() {
        Page page = page(
                text("h", 0.43, 0.07, 0.56, 0.08, true),
                text("t", 0.21, 0.12, 0.39, 0.13, false),
                text("l", 0.16, 0.14, 0.39, 0.95, false),
                text("r", 0.54, 0.12, 0.77, 0.95, false));

        ColumnLayout layout = ColumnLayout.detect(page, 0.25);

        assertThat(layout).isNotNull();
        assertThat(layout.columns()).hasSize(2);
        assertThat(layout.columnOf(page.blocks().get(1).bbox())).isEqualTo(1);
        assertThat(layout.columnOf(page.blocks().get(3).bbox())).isEqualTo(2);
        // 全寬標題、橫跨欄間的置中短句：跨欄
        assertThat(layout.columnOf(new BBox(0.1, 0.0, 0.9, 0.05))).isZero();
        assertThat(layout.columnOf(new BBox(0.35, 0.0, 0.6, 0.05))).isZero();
        assertThat(layout.columnOf(null)).isEqualTo(-1);
    }

    /** 專利說明書頁：兩欄中間夾一排行號，行號不串接兩欄，也不打斷分欄（欄號 -1 沿用前一塊）。 */
    @Test
    void lineNumberGutterDoesNotMergeColumns() {
        Page page = page(
                text("l", 0.13, 0.11, 0.48, 0.95, false),
                text("n1", 0.49, 0.22, 0.50, 0.23, false),
                text("n2", 0.49, 0.29, 0.50, 0.29, false),
                text("r", 0.51, 0.13, 0.86, 0.95, false));

        ColumnLayout layout = ColumnLayout.detect(page, 0.25);

        assertThat(layout).isNotNull();
        assertThat(layout.columns()).hasSize(2);
        assertThat(layout.columnOf(page.blocks().get(1).bbox())).isEqualTo(-1);
    }

    /** 單欄頁：縮排段落、靠右短句上下排列，不是分欄。 */
    @Test
    void singleColumnWithIndentIsNotColumns() {
        Page page = page(
                text("a", 0.10, 0.10, 0.50, 0.40, false),
                text("b", 0.55, 0.45, 0.90, 0.80, false));

        assertThat(ColumnLayout.detect(page, 0.25)).isNull();
    }

    /** 零星的並排短內容（例如簽名欄）高度不足，不算分欄。 */
    @Test
    void shortSideBySideContentIsIgnored() {
        Page page = page(
                text("a", 0.10, 0.90, 0.40, 0.93, false),
                text("b", 0.60, 0.90, 0.90, 0.93, false));

        assertThat(ColumnLayout.detect(page, 0.25)).isNull();
    }

    /** annotate 寫入每頁 layout，沒有 bbox 的頁為 null。 */
    @Test
    void annotateWritesLayoutPerPage() {
        Page two = page(text("l", 0.1, 0.1, 0.45, 0.9, false), text("r", 0.55, 0.1, 0.9, 0.9, false));
        Page none = new Page(2, null, null, List.of(new TextBlock("x", 2, null, false, TextRole.PARAGRAPH, "x", null)));
        UnifiedDoc doc = new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "t.pdf", "sha", new EngineInfo("t", "1"),
                java.time.Instant.EPOCH, List.of(two, none));

        UnifiedDoc out = ColumnLayout.annotate(doc, 0.25);

        assertThat(out.pages().get(0).layout().columns()).hasSize(2);
        assertThat(out.pages().get(1).layout()).isNull();
        // JSON 往返保留 layout
        assertThat(UnifiedDocJson.read(UnifiedDocJson.write(out)).pages().get(0).layout())
                .isEqualTo(out.pages().get(0).layout());
    }

    private static Page page(TextBlock... blocks) {
        return new Page(1, 612.0, 792.0, List.of(blocks));
    }

    private static TextBlock text(String id, double x0, double y0, double x1, double y1, boolean furniture) {
        return new TextBlock(id, 1, new BBox(x0, y0, x1, y1), furniture, TextRole.PARAGRAPH, id, null);
    }
}
