package io.docrefinery.core.doc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * UnifiedDoc 統一中繼資料的行為測試：座標正規化、表格展開、JSON 往返、文件層級查詢。
 */
class UnifiedDocTest {

    /** 左下原點的 PDF 座標（Docling 常見）要翻轉成左上原點的 0..1 比例。 */
    @Test
    void bboxFromBottomLeftPointsFlipsYAxis() {
        // 頁面 600x800 點，框左 60、上緣 700、右 300、下緣 600（左下原點）
        BBox box = BBox.fromPoints(60, 700, 300, 600, 600, 800, BBox.Origin.BOTTOM_LEFT);

        assertThat(box.x0()).isEqualTo(0.1);
        assertThat(box.y0()).isEqualTo(0.125);
        assertThat(box.x1()).isEqualTo(0.5);
        assertThat(box.y1()).isEqualTo(0.25);
    }

    /** 左上原點的座標只需除以頁寬高。 */
    @Test
    void bboxFromTopLeftPointsKeepsYAxis() {
        BBox box = BBox.fromPoints(60, 100, 300, 200, 600, 800, BBox.Origin.TOP_LEFT);

        assertThat(box.y0()).isEqualTo(0.125);
        assertThat(box.y1()).isEqualTo(0.25);
    }

    /** MinerU content_list 使用 0..1000 正規化座標。 */
    @Test
    void bboxFromPermille() {
        BBox box = BBox.fromPermille(100, 125, 500, 250);

        assertThat(box).isEqualTo(new BBox(0.1, 0.125, 0.5, 0.25));
    }

    @Test
    void bboxRejectsInvertedBox() {
        assertThatThrownBy(() -> new BBox(0.5, 0.1, 0.2, 0.3))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** 合併儲存格要展開填滿 grid，讓下游可直接以列欄取值。 */
    @Test
    void tableGridExpandsSpans() {
        TableBlock table = new TableBlock("t1", 1, null, false, 2, 3, List.of(
                new TableCell(0, 0, 1, 2, "地區", true, false),
                new TableCell(0, 2, 1, 1, "人數", true, false),
                new TableCell(1, 0, 1, 1, "臺北市", false, true),
                new TableCell(1, 1, 1, 1, "男", false, false),
                new TableCell(1, 2, 1, 1, "100", false, false)),
                "表 1", null);

        String[][] grid = table.grid();

        assertThat(grid[0]).containsExactly("地區", "地區", "人數");
        assertThat(grid[1]).containsExactly("臺北市", "男", "100");
    }

    /** 沒有被任何儲存格覆蓋的位置以空字串表示，不是 null。 */
    @Test
    void tableGridFillsEmptyPositionsWithBlank() {
        TableBlock table = new TableBlock("t1", 1, null, false, 1, 2,
                List.of(new TableCell(0, 0, 1, 1, "a", false, false)), null, null);

        assertThat(table.grid()[0]).containsExactly("a", "");
    }

    /** 多型 Block 必須能 JSON 往返且型別不遺失，這是快取與溯源的基礎。 */
    @Test
    void jsonRoundTripKeepsBlockTypes() {
        UnifiedDoc doc = sampleDoc();

        String json = UnifiedDocJson.write(doc);
        UnifiedDoc back = UnifiedDocJson.read(json);

        assertThat(json).contains("\"type\":\"text\"", "\"type\":\"table\"", "\"type\":\"image\"");
        // 文件層級的衍生檢視不應被序列化，避免 JSON 重複存一份
        assertThat(json).doesNotContain("\"tables\"", "\"textBlocks\"", "\"pageCount\"", "\"grid\"",
                "\"withIssues\"");
        assertThat(back).isEqualTo(doc);
    }

    /** 引擎回報的非致命問題（例如 Docling partial_success 的 errors）要能隨文件保存與還原。 */
    @Test
    void issuesSurviveJsonRoundTrip() {
        UnifiedDoc doc = sampleDoc().withIssues(List.of(new ParseIssue("pipeline/table_structure", "第 3 頁表格逾時", 3)));

        UnifiedDoc back = UnifiedDocJson.read(UnifiedDocJson.write(doc));

        assertThat(back.issues()).containsExactly(new ParseIssue("pipeline/table_structure", "第 3 頁表格逾時", 3));
        assertThat(back).isEqualTo(doc);
    }

    /** 1.0 版的快取 JSON 沒有 issues 欄位，讀回時視為空清單，不可失敗。 */
    @Test
    void readsSchema10JsonWithoutIssues() {
        String v10 = """
                {"schemaVersion":"1.0","sourceName":"a.pdf","sourceSha256":"abc",
                 "engine":{"name":"docling-serve","version":null},"parsedAt":"2026-11-06T00:00:00Z","pages":[]}""";

        UnifiedDoc doc = UnifiedDocJson.read(v10);

        assertThat(doc.issues()).isEmpty();
        assertThat(doc.schemaVersion()).isEqualTo("1.0");
    }

    @Test
    void newDocumentsDefaultToNoIssuesAndCurrentVersion13() {
        assertThat(sampleDoc().issues()).isEmpty();
        assertThat(UnifiedDoc.CURRENT_SCHEMA_VERSION).isEqualTo("1.4");
    }

    /** 1.2 新增 ImageBlock.innerTexts（圖表內的標籤文字），要能 JSON 往返。 */
    @Test
    void imageInnerTextsSurviveRoundTrip() {
        ImageBlock image = new ImageBlock("#/pictures/0", 1, null, false, "image/png", null, "images/x.png",
                "圖 1", List.of("待遇不符期望", "65.10%"));
        UnifiedDoc doc = new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "a.pdf", "sha",
                new EngineInfo("docling-serve", null), Instant.parse("2026-11-06T00:00:00Z"),
                List.of(new Page(1, null, null, List.of(image))));

        assertThat(UnifiedDocJson.read(UnifiedDocJson.write(doc)).images().getFirst().innerTexts())
                .containsExactly("待遇不符期望", "65.10%");
    }

    /** 1.1 的 JSON 沒有 innerTexts：讀回為空清單；舊的 8 參數建構子也是空清單。 */
    @Test
    void readsSchema11ImageWithoutInnerTexts() {
        String v11 = """
                {"schemaVersion":"1.1","sourceName":"a.pdf","sourceSha256":"abc",
                 "engine":{"name":"docling-serve","version":null},"parsedAt":"2026-11-06T00:00:00Z",
                 "pages":[{"pageNo":1,"width":null,"height":null,"blocks":[
                   {"type":"image","id":"#/pictures/0","pageNo":1,"bbox":null,"furniture":false,
                    "mimeType":"image/png","dataBase64":null,"sourceRef":"images/x.png","caption":null}]}]}""";

        assertThat(UnifiedDocJson.read(v11).images().getFirst().innerTexts()).isEmpty();
        assertThat(new ImageBlock("i", 1, null, false, null, null, null, null).innerTexts()).isEmpty();
    }

    @Test
    void documentLevelViewsCollectBlocksAcrossPages() {
        UnifiedDoc doc = sampleDoc();

        assertThat(doc.textBlocks()).extracting(TextBlock::text).containsExactly("標題", "內文");
        assertThat(doc.tables()).hasSize(1);
        assertThat(doc.images()).hasSize(1);
        assertThat(doc.pageCount()).isEqualTo(2);
    }

    /** 測試用的小型文件：兩頁，涵蓋三種 Block。 */
    private static UnifiedDoc sampleDoc() {
        Page p1 = new Page(1, 595.0, 842.0, List.of(
                new TextBlock("#/texts/0", 1, new BBox(0.1, 0.05, 0.9, 0.1), false, TextRole.TITLE, "標題", 1),
                new TableBlock("#/tables/0", 1, new BBox(0.1, 0.2, 0.9, 0.6), false, 1, 1,
                        List.of(new TableCell(0, 0, 1, 1, "x", false, false)), "表 1", null)));
        Page p2 = new Page(2, 595.0, 842.0, List.of(
                new TextBlock("#/texts/1", 2, null, false, TextRole.PARAGRAPH, "內文", null),
                new ImageBlock("#/pictures/0", 2, new BBox(0.2, 0.2, 0.4, 0.4), false,
                        "image/png", "iVBORw0KGgo=", null, "圖 1")));
        return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "sample.pdf",
                "abc123", new EngineInfo("docling-serve", null), Instant.parse("2026-11-06T00:00:00Z"),
                List.of(p1, p2));
    }
}
