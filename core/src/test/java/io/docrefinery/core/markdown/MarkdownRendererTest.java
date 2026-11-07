package io.docrefinery.core.markdown;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * UnifiedDoc → Markdown。產出的 MD 是預覽與日後進向量資料庫的正文格式。
 */
class MarkdownRendererTest {

    @Test
    void rendersHeadingLevels() {
        String md = render(page(1,
                text(TextRole.TITLE, "人力運用調查報告", null),
                text(TextRole.SECTION_HEADER, "調查結果", 1),
                text(TextRole.SECTION_HEADER, "非典型工作者", 2),
                text(TextRole.SECTION_HEADER, "沒有層級", null),
                text(TextRole.SECTION_HEADER, "很深", 9)));

        assertThat(md).contains("# 人力運用調查報告\n", "## 調查結果\n", "### 非典型工作者\n",
                "## 沒有層級\n", "###### 很深\n");
    }

    @Test
    void rendersParagraphListFormulaAndCode() {
        String md = render(page(1,
                text(TextRole.PARAGRAPH, "第一段。", null),
                text(TextRole.LIST_ITEM, "項目一", null),
                text(TextRole.LIST_ITEM, "項目二", null),
                text(TextRole.FORMULA, "r = a / b", null),
                text(TextRole.CODE, "x = 1", null)));

        assertThat(md).contains("第一段。\n\n", "- 項目一\n- 項目二\n", "$$\nr = a / b\n$$", "```\nx = 1\n```");
    }

    /** 沒有合併儲存格：GFM 表格，第一列當表頭；| 要跳脫、換行改 <br>。 */
    @Test
    void rendersSimpleTableAsGfm() {
        TableBlock table = new TableBlock("#/tables/0", 1, null, false, 2, 2, List.of(
                new TableCell(0, 0, 1, 1, "項目", true, false),
                new TableCell(0, 1, 1, 1, "114年", true, false),
                new TableCell(1, 0, 1, 1, "人數|千人", false, true),
                new TableCell(1, 1, 1, 1, "第一行\n第二行", false, false)),
                "表1 非典型工作者人數", null);

        String md = render(page(1, table));

        assertThat(md).contains(
                "**表1 非典型工作者人數**\n\n"
                        + "| 項目 | 114年 |\n"
                        + "| --- | --- |\n"
                        + "| 人數\\|千人 | 第一行<br>第二行 |\n");
    }

    /**
     * 有合併儲存格：輸出 HTML 表格保留 rowspan／colspan（GFM 無法表達）。
     * 整個 table 必須是一個連續的 HTML 區塊（中間不可有空行），儲存格文字要跳脫 HTML。
     */
    @Test
    void rendersMergedTableAsHtml() {
        TableBlock table = new TableBlock("#/tables/0", 1, null, false, 3, 3, List.of(
                new TableCell(0, 0, 2, 1, "項目", true, false),
                new TableCell(0, 1, 1, 2, "年別", true, false),
                new TableCell(1, 1, 1, 1, "113年", true, false),
                new TableCell(1, 2, 1, 1, "114年", true, false),
                new TableCell(2, 0, 1, 1, "<b>人數</b>&比率", false, true),
                new TableCell(2, 1, 1, 1, "11 580", false, false),
                new TableCell(2, 2, 1, 1, "第一行\n第二行", false, false)),
                "表2", null);

        String md = render(page(1, table));

        assertThat(md).contains("**表2**\n\n<table>\n"
                + "<tr><th rowspan=\"2\">項目</th><th colspan=\"2\">年別</th></tr>\n"
                + "<tr><th>113年</th><th>114年</th></tr>\n"
                + "<tr><td>&lt;b&gt;人數&lt;/b&gt;&amp;比率</td><td>11 580</td><td>第一行<br>第二行</td></tr>\n"
                + "</table>\n\n");
        String tableBlock = md.substring(md.indexOf("<table>"), md.indexOf("</table>"));
        assertThat(tableBlock).doesNotContain("\n\n").doesNotContain("| --- |");
    }

    /** Docling 把表名同時放在 TableBlock.caption 與緊接的 CAPTION 文字區塊：只輸出一次。註解要保留。 */
    @Test
    void captionIsRenderedOnceAndFootnoteKept() {
        TableBlock table = new TableBlock("#/tables/0", 1, null, false, 1, 1,
                List.of(new TableCell(0, 0, 1, 1, "x", true, false)), "表1 人數", null);

        String md = render(page(1, table,
                text(TextRole.CAPTION, "表1 人數", null),
                text(TextRole.FOOTNOTE, "註：單位為千人。", null)));

        assertThat(md.split("表1 人數", -1)).hasSize(2);
        assertThat(md).contains("註：單位為千人。");
    }

    @Test
    void rendersImageWithLinkerAndCaption() {
        ImageBlock image = new ImageBlock("#/pictures/0", 2, null, false, "image/png", null,
                "images/sha/p2-0.png", "圖 1 趨勢");

        String md = MarkdownRenderer.render(doc(page(2, image, text(TextRole.CAPTION, "圖 1 趨勢", null))),
                img -> "/files/" + img.sourceRef());

        assertThat(md).contains("![圖 1 趨勢](/files/images/sha/p2-0.png)\n\n*圖 1 趨勢*");
        assertThat(md.split("圖 1 趨勢", -1)).hasSize(3);
    }

    /** 預設連結就是物件鍵（進向量資料庫時使用）。 */
    @Test
    void defaultLinkIsSourceRef() {
        ImageBlock image = new ImageBlock("#/pictures/0", 1, null, false, "image/png", null,
                "images/sha/p1-0.png", null);

        assertThat(MarkdownRenderer.render(doc(page(1, image)))).contains("![](images/sha/p1-0.png)");
    }

    /** 頁首、頁尾、頁碼不進 MD。 */
    @Test
    void skipsFurniture() {
        String md = render(page(1,
                new TextBlock("h", 1, null, true, TextRole.PAGE_HEADER, "(4)", null),
                text(TextRole.PARAGRAPH, "內文", null),
                new TextBlock("f", 1, null, true, TextRole.PAGE_FOOTER, "行政院主計總處", null)));

        assertThat(md).doesNotContain("(4)", "行政院主計總處").contains("內文");
    }

    /** 每頁前加頁碼標記（HTML 註解），預覽依此分頁、日後切塊依此溯源。 */
    @Test
    void addsPageMarkersInOrder() {
        String md = MarkdownRenderer.render(doc(
                page(16, text(TextRole.PARAGRAPH, "甲", null)),
                page(17, text(TextRole.PARAGRAPH, "乙", null))));

        assertThat(md).startsWith("<!-- page 16 -->\n\n甲");
        assertThat(md.indexOf("<!-- page 17 -->")).isGreaterThan(md.indexOf("甲"));
        assertThat(MarkdownRenderer.PAGE_MARKER.matcher(md).results().count()).isEqualTo(2);
    }

    /** 頁尾是清單時，下一頁標記前要有空行，否則會被併進清單項目（PPTX 投影片常見）。 */
    @Test
    void pageMarkerAfterListStartsNewBlock() {
        String md = MarkdownRenderer.render(doc(
                page(1, text(TextRole.LIST_ITEM, "簡報內文", null)),
                page(2, text(TextRole.TITLE, "第二張", null))));

        assertThat(md).contains("- 簡報內文\n\n<!-- page 2 -->");
    }

    /** 跳脫 HTML 是預覽的責任；MD 保留原文。 */
    @Test
    void keepsRawTextUnchanged() {
        assertThat(render(page(1, text(TextRole.PARAGRAPH, "<script>alert(1)</script>", null))))
                .contains("<script>alert(1)</script>");
    }

    /** 多欄頁：跨欄標題在前，欄內區塊依欄分組並以註解標記包起來。 */
    @Test
    void multiColumnPageIsWrappedInColumnMarkers() {
        io.docrefinery.core.doc.BBox wide = new io.docrefinery.core.doc.BBox(0.1, 0.0, 0.9, 0.05);
        Page page = new Page(1, 612.0, 792.0, List.of(
                new TextBlock("t", 1, wide, false, TextRole.SECTION_HEADER, "Title", null),
                new TextBlock("l", 1, new io.docrefinery.core.doc.BBox(0.1, 0.1, 0.45, 0.9), false,
                        TextRole.PARAGRAPH, "Left", null),
                new TextBlock("r", 1, new io.docrefinery.core.doc.BBox(0.55, 0.1, 0.9, 0.9), false,
                        TextRole.PARAGRAPH, "Right", null),
                new TextBlock("n", 1, new io.docrefinery.core.doc.BBox(0.49, 0.3, 0.5, 0.31), false,
                        TextRole.PARAGRAPH, "15", null)));
        Page withLayout = page.withLayout(io.docrefinery.core.doc.ColumnLayout.detect(page, 0.25));

        String md = render(withLayout);

        assertThat(md).containsSubsequence("## Title", "<!-- columns 2 -->", "<!-- column 1 -->", "Left",
                "<!-- column 2 -->", "Right", "<!-- /columns -->");
        // 欄間行號略過
        assertThat(md).doesNotContain("15");
        // 單欄頁沒有標記
        assertThat(render(page)).doesNotContain("<!-- columns");
    }

    private static String render(Page page) {
        return MarkdownRenderer.render(doc(page));
    }

    private static UnifiedDoc doc(Page... pages) {
        return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "a.pdf", "sha", new EngineInfo("docling-serve", "1"),
                Instant.parse("2026-11-06T00:00:00Z"), List.of(pages));
    }

    private static Page page(int no, Block... blocks) {
        return new Page(no, null, null, List.of(blocks));
    }

    /** 單一表格可獨立轉 MD（切塊時每個表格自成一塊），格式與整份輸出一致。 */
    @Test
    void rendersSingleTableStandalone() {
        TableBlock table = new TableBlock("#/tables/0", 1, null, false, 2, 1, List.of(
                new TableCell(0, 0, 1, 1, "項目", true, false),
                new TableCell(1, 0, 1, 1, "人數", false, false)), "表1 人數", null);

        assertThat(MarkdownRenderer.renderTable(table)).isEqualTo("**表1 人數**\n\n| 項目 |\n| --- |\n| 人數 |\n\n");
    }

    private static TextBlock text(TextRole role, String text, Integer level) {
        return new TextBlock("#/texts/0", 1, null, false, role, text, level);
    }
}
