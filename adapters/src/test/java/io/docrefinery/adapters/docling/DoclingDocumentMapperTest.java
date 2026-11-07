package io.docrefinery.adapters.docling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.docrefinery.adapters.TestResources;
import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * DoclingDocument（json_content）→ UnifiedDoc 的轉換測試。
 */
class DoclingDocumentMapperTest {

    private static final EngineInfo ENGINE = new EngineInfo("docling-serve", "1.38.2");

    /** 真實樣本：114 年人力運用調查報告第 16 頁（docling-serve 1.38.2 CPU 版輸出）。 */
    @Test
    void mapsRealReportPageWithTable() {
        JsonNode response = TestResources.json("docling/convert-response-p16.json");

        UnifiedDoc doc = DoclingDocumentMapper.map(response.get("document").get("json_content"),
                "report.pdf", "sha", ENGINE);

        assertThat(doc.pages()).singleElement().satisfies(page -> {
            assertThat(page.pageNo()).isEqualTo(16);
            assertThat(page.width()).isEqualTo(595.32);
            assertThat(page.height()).isEqualTo(841.92);
        });

        TableBlock table = doc.tables().getFirst();
        assertThat(table.numRows()).isEqualTo(61);
        assertThat(table.numCols()).isEqualTo(7);
        assertThat(table.caption()).startsWith("表1 非典型工作者人數");
        assertThat(table.grid()[0][1]).isEqualTo("109年");
        assertThat(table.cells()).anySatisfy(c -> assertThat(c.columnHeader()).isTrue());
        // 原始框：t=752.95、BOTTOMLEFT、頁高 841.92 → 上緣比例 ≈ 0.1057
        assertThat(table.bbox().y0()).isCloseTo((841.92 - 752.9464063166893) / 841.92, within(1e-9));

        // 頁首頁碼 "(4)" 為 furniture；表名與註解也保留為文字區塊
        assertThat(doc.textBlocks()).anySatisfy(t -> {
            assertThat(t.text()).isEqualTo("(4)");
            assertThat(t.role()).isEqualTo(TextRole.PAGE_HEADER);
            assertThat(t.furniture()).isTrue();
        });
        assertThat(doc.textBlocks()).extracting(TextBlock::role).contains(TextRole.CAPTION, TextRole.FOOTNOTE);

        assertThat(doc.engine()).isEqualTo(ENGINE);
        assertThat(doc.sourceSha256()).isEqualTo("sha");
        assertThat(doc.schemaVersion()).isEqualTo(UnifiedDoc.CURRENT_SCHEMA_VERSION);
    }

    /**
     * 真實樣本第 17 頁：一張圖（內含兩個圓餅圖）有 40 個子文字（2 個圖標題 + 38 個標籤數字），
     * 且 picture.captions 為空。圖標題要變成圖說，其餘掛在 innerTexts，都不可變成獨立段落。
     */
    @Test
    void attachesPictureChildTextsToImage() {
        JsonNode response = TestResources.json("docling/convert-response-p17.json");

        UnifiedDoc doc = DoclingDocumentMapper.map(response.get("document").get("json_content"),
                "report.pdf", "sha", ENGINE);

        ImageBlock image = doc.images().getFirst();
        assertThat(image.caption()).isEqualTo("圖1 失業者曾遇就業機會卻未接受之主要原因 圖2 失業者未遇就業機會之主要原因");
        assertThat(image.innerTexts()).hasSize(38).startsWith("待遇不符期望", "65.10%");
        // 只剩圖外的 6 個文字區塊（含頁首）
        assertThat(doc.textBlocks()).hasSize(6);
        assertThat(doc.textBlocks()).extracting(TextBlock::text).doesNotContain("65.10%", "待遇不符期望");
    }

    /** 閱讀順序依 body 樹走訪：群組要展開，表格/圖片的子項（表名）緊接在後。 */
    @Test
    void followsBodyTreeForReadingOrder() {
        UnifiedDoc doc = mapSynthetic();

        Page p1 = doc.pages().get(0);
        assertThat(p1.blocks()).extracting(Block::id)
                .containsExactly("#/texts/0", "#/texts/1", "#/texts/2", "#/texts/5");

        Page p2 = doc.pages().get(1);
        assertThat(p2.blocks()).extracting(Block::id)
                .containsExactly("#/pictures/0", "#/texts/3", "#/texts/4", "#/texts/6");
    }

    @Test
    void mapsRolesLevelsAndFurniture() {
        UnifiedDoc doc = mapSynthetic();

        assertThat(text(doc, "#/texts/0").role()).isEqualTo(TextRole.TITLE);
        assertThat(text(doc, "#/texts/1").role()).isEqualTo(TextRole.LIST_ITEM);
        TextBlock header = text(doc, "#/texts/4");
        assertThat(header.role()).isEqualTo(TextRole.SECTION_HEADER);
        assertThat(header.level()).isEqualTo(2);
        TextBlock footer = text(doc, "#/texts/5");
        assertThat(footer.role()).isEqualTo(TextRole.PAGE_FOOTER);
        assertThat(footer.furniture()).isTrue();
        assertThat(text(doc, "#/texts/0").furniture()).isFalse();
    }

    /** 沒有被任何節點引用的項目不能遺失，補在所屬頁面最後。 */
    @Test
    void keepsOrphanItems() {
        UnifiedDoc doc = mapSynthetic();

        assertThat(text(doc, "#/texts/6").text()).isEqualTo("未被任何節點引用的孤兒段落");
    }

    @Test
    void normalizesBothCoordinateOrigins() {
        UnifiedDoc doc = mapSynthetic();

        // BOTTOMLEFT：t=760,b=720,頁高 800 → y0=0.05, y1=0.1
        assertThat(text(doc, "#/texts/0").bbox().y0()).isCloseTo(0.05, within(1e-9));
        assertThat(text(doc, "#/texts/0").bbox().y1()).isCloseTo(0.1, within(1e-9));
        // TOPLEFT：t=100,b=120 → y0=0.125, y1=0.15
        assertThat(text(doc, "#/texts/1").bbox().y0()).isCloseTo(0.125, within(1e-9));
        assertThat(text(doc, "#/texts/1").bbox().y1()).isCloseTo(0.15, within(1e-9));
    }

    @Test
    void extractsEmbeddedPictureAndCaption() {
        UnifiedDoc doc = mapSynthetic();

        ImageBlock image = doc.images().getFirst();
        assertThat(image.pageNo()).isEqualTo(2);
        assertThat(image.mimeType()).isEqualTo("image/png");
        assertThat(image.dataBase64()).isEqualTo("iVBORw0KGgo=");
        assertThat(image.sourceRef()).isNull();
        assertThat(image.caption()).isEqualTo("圖 1 非典型工作者趨勢");
        // docling 本地圖片分類（do_picture_classification）：取最高分的類別
        assertThat(image.pictureClass()).isEqualTo("line_chart");
        assertThat(image.pictureClassConfidence()).isEqualTo(0.91);
    }

    /** 沒有分類註記（未開分類或舊輸出）時為 null。 */
    @Test
    void pictureClassIsNullWithoutAnnotation() {
        UnifiedDoc doc = DoclingDocumentMapper.map(TestResources.json("docling/convert-response-p16.json"),
                "p16.pdf", "sha", ENGINE);

        assertThat(doc.images()).allSatisfy(i -> assertThat(i.pictureClass()).isNull());
    }

    private static UnifiedDoc mapSynthetic() {
        return DoclingDocumentMapper.map(TestResources.json("docling/synthetic-document.json"),
                "synthetic.pdf", "sha", ENGINE);
    }

    private static TextBlock text(UnifiedDoc doc, String id) {
        return doc.textBlocks().stream().filter(t -> t.id().equals(id)).findFirst().orElseThrow();
    }
}
