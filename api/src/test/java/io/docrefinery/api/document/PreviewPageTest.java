package io.docrefinery.api.document;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.ParseIssue;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 預覽頁 HTML：依頁分段、跳脫原文 HTML、表格與圖片正確呈現。
 */
class PreviewPageTest {

    @Test
    void rendersPagesTablesImagesAndIssues() {
        UnifiedDoc doc = new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "報告<1>.pdf", "sha",
                new EngineInfo("docling-serve", "1.38.2"), Instant.parse("2026-11-06T00:00:00Z"), List.of(
                new Page(16, null, null, List.of(
                        new TextBlock("t", 16, null, false, TextRole.PARAGRAPH, "內文", null),
                        new TableBlock("tb", 16, null, false, 2, 2, List.of(
                                new TableCell(0, 0, 1, 1, "年", true, false),
                                new TableCell(0, 1, 1, 1, "人數", true, false),
                                new TableCell(1, 0, 1, 1, "114", false, false),
                                new TableCell(1, 1, 1, 1, "799", false, false)), "表1", null))),
                new Page(17, null, null, List.of(
                        new ImageBlock("i", 17, null, false, "image/png", null, "images/sha/p17-0.png", "圖 1")))),
                List.of(new ParseIssue("pipeline", "第 17 頁表格逾時", 17), new ParseIssue(null, "整份警告", null)));

        String html = PreviewPage.render(doc, img -> "/api/v1/documents/d1/images/p17-0.png");

        assertThat(html).startsWith("<!DOCTYPE html>");
        assertThat(html).contains("第 16 頁", "第 17 頁");
        assertThat(html.indexOf("第 16 頁")).isLessThan(html.indexOf("<table>"));
        assertThat(html).contains("<th>年</th>", "<td>799</td>");
        assertThat(html).contains("<img src=\"/api/v1/documents/d1/images/p17-0.png\" alt=\"圖 1\"");
        assertThat(html).contains("第 17 頁表格逾時", "整份警告");
        assertThat(html.indexOf("第 17 頁表格逾時")).isGreaterThan(html.indexOf("第 17 頁"));
        // 標頭資訊要跳脫
        assertThat(html).contains("報告&lt;1&gt;.pdf", "docling-serve 1.38.2");
        // 頁碼標記不該以文字出現
        assertThat(html).doesNotContain("&lt;!-- page");
    }

    /** PDF 原文可能含 HTML：必須跳脫，不可在預覽頁執行。 */
    @Test
    void escapesRawHtmlFromSource() {
        UnifiedDoc doc = new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "a.pdf", "sha",
                new EngineInfo("docling-serve", null), Instant.now(), List.of(new Page(1, null, null, List.of(
                new TextBlock("t", 1, null, false, TextRole.PARAGRAPH, "<script>alert(1)</script>", null),
                new ImageBlock("i", 1, null, false, "image/png", null, "x", "惡意")))));

        String html = PreviewPage.render(doc, img -> "javascript:alert(1)");

        assertThat(html).doesNotContain("<script>alert(1)</script>").contains("&lt;script&gt;");
        assertThat(html).doesNotContain("src=\"javascript:");
    }
}
