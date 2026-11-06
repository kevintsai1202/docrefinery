package io.docrefinery.adapters.mineru;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.adapters.TestResources;
import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import org.junit.jupiter.api.Test;

/**
 * MinerU content_list（V1）→ UnifiedDoc 的轉換測試。fixture 為合成資料，見 resources/mineru/README.md。
 */
class MinerUContentListMapperTest {

    private static final EngineInfo ENGINE = new EngineInfo("mineru", null);

    private final UnifiedDoc doc = MinerUContentListMapper.map(
            TestResources.json("mineru/content-list-synthetic.json"), "report.pdf", "sha", ENGINE);

    /** page_idx 0 起算轉成 1 起算；中間沒有內容的頁也要建立空頁，頁碼才連續。 */
    @Test
    void buildsContinuousPagesFromZeroBasedIndex() {
        assertThat(doc.pages()).extracting(p -> p.pageNo()).containsExactly(1, 2, 3);
        assertThat(doc.pages().get(1).blocks()).isEmpty();
        // content_list 不提供頁面尺寸
        assertThat(doc.pages().getFirst().width()).isNull();
    }

    @Test
    void convertsPermilleBboxToRatio() {
        TextBlock heading = doc.textBlocks().get(1);

        assertThat(heading.bbox()).isEqualTo(new BBox(0.1, 0.1, 0.9, 0.15));
    }

    @Test
    void mapsTextRolesAndFurniture() {
        assertThat(doc.pages().getFirst().blocks()).extracting(Block::furniture)
                .containsExactly(true, false, false, false, false, true);

        TextBlock heading = doc.textBlocks().get(1);
        assertThat(heading.role()).isEqualTo(TextRole.SECTION_HEADER);
        assertThat(heading.level()).isEqualTo(1);
        assertThat(doc.textBlocks().get(2).role()).isEqualTo(TextRole.PARAGRAPH);
        assertThat(doc.textBlocks()).filteredOn(t -> t.role() == TextRole.FORMULA)
                .singleElement().extracting(TextBlock::text).isEqualTo("$$r = a / b$$");
        assertThat(doc.textBlocks()).filteredOn(t -> t.text().equals("(4)"))
                .singleElement().extracting(TextBlock::role).isEqualTo(TextRole.PAGE_FOOTER);
    }

    /** HTML 表格的 rowspan / colspan 要還原成儲存格跨度，th 視為欄標題。 */
    @Test
    void parsesHtmlTableWithSpans() {
        TableBlock table = doc.tables().getFirst();

        assertThat(table.numRows()).isEqualTo(3);
        assertThat(table.numCols()).isEqualTo(3);
        assertThat(table.caption()).isEqualTo("表1 非典型工作者人數");
        assertThat(table.html()).startsWith("<table>");
        assertThat(table.cells().getFirst()).satisfies(c -> {
            assertThat(c.text()).isEqualTo("項目");
            assertThat(c.rowSpan()).isEqualTo(2);
            assertThat(c.columnHeader()).isTrue();
        });

        String[][] grid = table.grid();
        assertThat(grid[0]).containsExactly("項目", "年別", "年別");
        assertThat(grid[1]).containsExactly("項目", "113年", "114年");
        assertThat(grid[2]).containsExactly("總就業人數", "11 580", "11 635");
    }

    /** 圖片只給相對路徑，放在 sourceRef，內容待下游從結果包取回。 */
    @Test
    void mapsImageAsSourceReference() {
        ImageBlock image = doc.images().getFirst();

        assertThat(image.pageNo()).isEqualTo(3);
        assertThat(image.sourceRef()).isEqualTo("images/fig-1.jpg");
        assertThat(image.dataBase64()).isNull();
        assertThat(image.mimeType()).isEqualTo("image/jpeg");
        assertThat(image.caption()).isEqualTo("圖 1 非典型工作者趨勢");
    }

    /** list 類型展開成多個 LIST_ITEM，順序不變。 */
    @Test
    void expandsListItems() {
        assertThat(doc.pages().get(2).blocks()).filteredOn(TextBlock.class::isInstance)
                .map(TextBlock.class::cast)
                .extracting(TextBlock::text)
                .containsExactly("第一點", "第二點", "行政院主計總處");
    }

    /** 未知的 type 不可讓整份文件失敗，保留文字為 OTHER。 */
    @Test
    void keepsUnknownTypesAsOther() {
        UnifiedDoc d = MinerUContentListMapper.map(TestResources.jsonOf("""
                [{"type":"aside_text","text":"側欄","page_idx":0}]"""), "x.pdf", "sha", ENGINE);

        assertThat(d.textBlocks()).singleElement().satisfies(t -> {
            assertThat(t.role()).isEqualTo(TextRole.OTHER);
            assertThat(t.text()).isEqualTo("側欄");
            assertThat(t.bbox()).isNull();
        });
    }
}
