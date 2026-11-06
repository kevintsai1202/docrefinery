package io.docrefinery.adapters.text;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * OCR 文字簡轉繁：只處理指定的（掃描）頁，文字層頁面不動。
 */
class OcrTextNormalizerTest {

    @Test
    void convertsSimplifiedOnScannedPagesOnly() {
        UnifiedDoc doc = doc(page(1, "年龄别人数"), page(2, "年龄别人数"));

        UnifiedDoc out = OcrTextNormalizer.toTraditional(doc, Set.of(2));

        assertThat(out.pages().get(0).blocks()).first().extracting(b -> ((TextBlock) b).text()).isEqualTo("年龄别人数");
        assertThat(out.pages().get(1).blocks()).first().extracting(b -> ((TextBlock) b).text()).isEqualTo("年齡別人數");
    }

    /** 表格儲存格、圖說、圖內文字都要轉；結構不變。 */
    @Test
    void convertsTablesAndImages() {
        TableBlock table = new TableBlock("t", 1, null, false, 1, 2, List.of(
                new TableCell(0, 0, 1, 1, "总就业人数", true, false),
                new TableCell(0, 1, 1, 1, "11 635", false, false)), "表1 人数", null);
        ImageBlock image = new ImageBlock("i", 1, null, false, "image/png", null, "images/x.png", "图1 年龄",
                List.of("失业者"));
        UnifiedDoc out = OcrTextNormalizer.toTraditional(doc(new Page(1, null, null, List.of(table, image))), Set.of(1));

        TableBlock t = out.tables().getFirst();
        assertThat(t.cells()).extracting(TableCell::text).containsExactly("總就業人數", "11 635");
        assertThat(t.caption()).isEqualTo("表1 人數");
        assertThat(t.cells().getFirst().columnHeader()).isTrue();
        ImageBlock img = out.images().getFirst();
        assertThat(img.caption()).isEqualTo("圖1 年齡");
        assertThat(img.innerTexts()).containsExactly("失業者");
        assertThat(img.sourceRef()).isEqualTo("images/x.png");
    }

    /** 本來就是正確繁體、但轉換器會改成台灣異體的字（占→佔、台→臺）保留原字；已是繁體的詞不變。 */
    @Test
    void keepsValidTraditionalCharacters() {
        UnifiedDoc out = OcrTextNormalizer.toTraditional(doc(page(1, "占总就业人数比率 台北 里程 皇后 臺北市")), Set.of(1));

        assertThat(((TextBlock) out.pages().getFirst().blocks().getFirst()).text())
                .isEqualTo("占總就業人數比率 台北 里程 皇后 臺北市");
    }

    @Test
    void noScannedPagesReturnsSameDocument() {
        UnifiedDoc doc = doc(page(1, "人数"));

        assertThat(OcrTextNormalizer.toTraditional(doc, Set.of())).isSameAs(doc);
    }

    private static UnifiedDoc doc(Page... pages) {
        return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "a.pdf", "sha", new EngineInfo("docling-serve", "1"),
                Instant.parse("2026-11-06T00:00:00Z"), List.of(pages));
    }

    private static Page page(int no, String text) {
        return new Page(no, null, null, List.of(new TextBlock("t", no, null, false, TextRole.PARAGRAPH, text, null)));
    }
}
