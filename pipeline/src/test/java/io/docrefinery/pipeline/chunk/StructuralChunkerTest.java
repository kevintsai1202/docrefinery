package io.docrefinery.pipeline.chunk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 結構切塊：依標題階層與頁碼由程式切，不交給模型；每個非裝飾 Block 都要落在切塊或明列略過原因。
 */
class StructuralChunkerTest {

    private final StructuralChunker chunker = new StructuralChunker(new ChunkerOptions(60, ChunkerOptions.DEFAULT_TABLE_NOTE_PREFIXES));

    @Test
    void headingPathFollowsLevelsIncludingSkippedLevels() {
        UnifiedDoc doc = doc(page(1,
                text("t0", TextRole.TITLE, "勞動統計", null),
                text("h1", TextRole.SECTION_HEADER, "壹、就業", 1),
                text("h3", TextRole.SECTION_HEADER, "（一）非典型", 3),
                text("p1", TextRole.PARAGRAPH, "非典型工作者 79.9 萬人。", null),
                text("h2", TextRole.SECTION_HEADER, "貳、失業", 1),
                text("p2", TextRole.PARAGRAPH, "失業者 40.4 萬人。", null)));

        List<Chunk> chunks = chunker.chunk(doc).chunks();

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).headingPath()).containsExactly("勞動統計", "壹、就業", "（一）非典型");
        // 標題文字併入其後第一個切塊，標題 Block 因此被涵蓋
        assertThat(chunks.get(0).blockIds()).containsExactly("t0", "h1", "h3", "p1");
        assertThat(chunks.get(0).content()).contains("（一）非典型").contains("79.9 萬人");
        assertThat(chunks.get(1).headingPath()).containsExactly("勞動統計", "貳、失業");
    }

    @Test
    void paragraphsAccumulateUpToMaxAndFlushOnPageChange() {
        UnifiedDoc doc = doc(
                page(1,
                        text("a", TextRole.PARAGRAPH, "甲".repeat(25), null),
                        text("b", TextRole.PARAGRAPH, "乙".repeat(25), null),
                        text("c", TextRole.PARAGRAPH, "丙".repeat(25), null)),
                page(2, text("d", TextRole.PARAGRAPH, "丁".repeat(10), null)));

        List<Chunk> chunks = chunker.chunk(doc).chunks();

        assertThat(chunks).extracting(Chunk::blockIds)
                .containsExactly(List.of("a", "b"), List.of("c"), List.of("d"));
        assertThat(chunks).extracting(Chunk::pageFrom).containsExactly(1, 1, 2);
        assertThat(chunks).allSatisfy(c -> assertThat(c.pageTo()).isEqualTo(c.pageFrom()));
        assertThat(chunks).extracting(Chunk::ordinal).containsExactly(0, 1, 2);
    }

    /** OCR 頁常整頁一個大段落：依句末標點切，同一 Block id 出現在多個切塊。 */
    @Test
    void oversizeParagraphIsSplitOnSentenceEnds() {
        String para = "第一句很長" + "字".repeat(30) + "。第二句" + "字".repeat(30) + "！第三句結束。";
        UnifiedDoc doc = doc(page(1, text("big", TextRole.PARAGRAPH, para, null)));

        List<Chunk> chunks = chunker.chunk(doc).chunks();

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).allSatisfy(c -> {
            assertThat(c.content().length()).isLessThanOrEqualTo(60);
            assertThat(c.blockIds()).containsExactly("big");
        });
        assertThat(String.join("", chunks.stream().map(Chunk::content).toList())).isEqualTo(para);
    }

    /** 表格切塊只放說明：表名、欄標題、列標籤與附註，不放數值（數字改走表格資料查詢）。 */
    @Test
    void tableSummaryOnlyHasLabelsNotValues() {
        StructuralChunker summary = new StructuralChunker(new ChunkerOptions(800,
                ChunkerOptions.DEFAULT_TABLE_NOTE_PREFIXES, true));
        TableBlock t = new TableBlock("t1", 1, null, false, 3, 3, List.of(
                new TableCell(0, 0, 1, 1, "", true, false), new TableCell(0, 1, 1, 1, "113年", true, false),
                new TableCell(0, 2, 1, 1, "114年", true, false),
                new TableCell(1, 0, 1, 1, "男性 (千人)", false, true), new TableCell(1, 1, 1, 1, "448", false, false),
                new TableCell(1, 2, 1, 1, "443", false, false),
                new TableCell(2, 0, 1, 1, "女性 (千人)", false, true), new TableCell(2, 1, 1, 1, "356", false, false),
                new TableCell(2, 2, 1, 1, "356", false, false)), "表1 非典型工作者人數", null);
        UnifiedDoc doc = doc(page(1, t, text("src", TextRole.PARAGRAPH, "資料來源：人力資源調查。", null)));

        Chunk c = summary.chunk(doc).chunks().getFirst();

        assertThat(c.kind()).isEqualTo(ChunkKind.TABLE);
        assertThat(c.content()).contains("表1 非典型工作者人數").contains("欄：113年、114年")
                .contains("列：男性 (千人)、女性 (千人)").contains("數值請以表格資料查詢取得").contains("資料來源")
                .doesNotContain("448").doesNotContain("356");
    }

    /** 文字型表格（比較表、說明表）：只放結構時內容會遺失，改放全文；混合表附上文字格，數值仍不放。 */
    @Test
    void textTablesKeepTheirText() {
        StructuralChunker summary = new StructuralChunker(new ChunkerOptions(2000,
                ChunkerOptions.DEFAULT_TABLE_NOTE_PREFIXES, true));
        TableBlock compare = new TableBlock("t1", 1, null, false, 3, 3, List.of(
                new TableCell(0, 0, 1, 1, "單位", true, false), new TableCell(0, 1, 1, 1, "服務對象", true, false),
                new TableCell(0, 2, 1, 1, "主要功能", true, false),
                new TableCell(1, 0, 1, 1, "A單位", false, true), new TableCell(1, 1, 1, 1, "失能長者", false, false),
                new TableCell(1, 2, 1, 1, "個案管理與照顧計畫", false, false),
                new TableCell(2, 0, 1, 1, "C單位", false, true), new TableCell(2, 1, 1, 1, "社區長者", false, false),
                new TableCell(2, 2, 1, 1, "巷弄長照站", false, false)), "長照服務體系", null);
        TableBlock mixed = new TableBlock("t2", 1, null, false, 3, 3, List.of(
                new TableCell(0, 0, 1, 1, "", true, false), new TableCell(0, 1, 1, 1, "人數", true, false),
                new TableCell(0, 2, 1, 1, "說明", true, false),
                new TableCell(1, 0, 1, 1, "男", false, true), new TableCell(1, 1, 1, 1, "443", false, false),
                new TableCell(1, 2, 1, 1, "含部分工時", false, false),
                new TableCell(2, 0, 1, 1, "女", false, true), new TableCell(2, 1, 1, 1, "356", false, false),
                new TableCell(2, 2, 1, 1, "556", false, false)), "表2 人數", null);

        List<Chunk> chunks = summary.chunk(doc(page(1, compare), page(2, mixed))).chunks();

        assertThat(chunks.get(0).content()).contains("個案管理與照顧計畫").contains("巷弄長照站");
        // 文字矩陣：一列一筆紀錄，欄名和內容放在一起（檢索「C單位的主要功能」能命中同一行）
        assertThat(chunks.get(0).content()).contains("長照服務體系")
                .contains("- A單位｜服務對象：失能長者；主要功能：個案管理與照顧計畫")
                .contains("- C單位｜服務對象：社區長者；主要功能：巷弄長照站")
                .doesNotContain("| --- |");
        assertThat(chunks.get(1).content()).contains("文字內容：含部分工時").doesNotContain("443");
    }

    /** 表格自成一塊；重複表名的 CAPTION 與緊接的註解（資料來源、說明、FOOTNOTE）併入表格切塊。 */
    @Test
    void tableOwnsChunkWithCaptionAndNotes() {
        UnifiedDoc doc = doc(page(1,
                text("p0", TextRole.PARAGRAPH, "前文。", null),
                table("t1", "表1 人數"),
                text("cap", TextRole.CAPTION, "表1 人數", null),
                text("fn", TextRole.FOOTNOTE, "說明：1.非典型工作含部分時間。", null),
                text("src", TextRole.PARAGRAPH, "資料來源：人力資源調查。", null),
                text("p1", TextRole.PARAGRAPH, "後文。", null)));

        List<Chunk> chunks = chunker.chunk(doc).chunks();

        assertThat(chunks).extracting(Chunk::kind).containsExactly(ChunkKind.TEXT, ChunkKind.TABLE, ChunkKind.TEXT);
        Chunk t = chunks.get(1);
        assertThat(t.blockIds()).containsExactly("t1", "cap", "fn", "src");
        assertThat(t.content()).contains("**表1 人數**").contains("| 項目 |").contains("說明：").contains("資料來源：");
        assertThat(chunks.get(2).blockIds()).containsExactly("p1");
    }

    @Test
    void imageWithCaptionBecomesChunkAndWithoutCaptionIsSkipped() {
        UnifiedDoc doc = doc(page(1,
                image("i1", "圖1 失業原因"),
                text("cap", TextRole.CAPTION, "圖1 失業原因", null),
                image("i2", null)));

        ChunkResult r = chunker.chunk(doc);

        assertThat(r.chunks()).singleElement().satisfies(c -> {
            assertThat(c.kind()).isEqualTo(ChunkKind.IMAGE);
            assertThat(c.blockIds()).containsExactly("i1", "cap");
            assertThat(c.content()).contains("圖1 失業原因");
        });
        assertThat(r.skipped()).containsExactly(new SkippedBlock(1, "i2", "圖片無圖說"));
    }

    /** 頁首頁尾（含引擎未標 furniture 的 PAGE_HEADER）略過並記錄原因。 */
    @Test
    void furnitureIsSkippedWithReason() {
        TextBlock flagged = new TextBlock("f1", 1, null, true, TextRole.PARAGRAPH, "(4)", null);
        UnifiedDoc doc = doc(page(1, flagged,
                text("h", TextRole.PAGE_HEADER, "勞動部", null),
                text("p", TextRole.PARAGRAPH, "內文。", null)));

        ChunkResult r = chunker.chunk(doc);

        assertThat(r.skipped()).extracting(SkippedBlock::blockId).containsExactly("f1", "h");
        assertThat(r.chunks()).singleElement().extracting(Chunk::blockIds).isEqualTo(List.of("p"));
    }

    /** 孤立的短數字（雙欄專利的行號 5、20，圖式頁的圖號殘字）不成切塊，記為略過。 */
    @Test
    void standaloneNumbersAreSkipped() {
        UnifiedDoc doc = doc(page(1,
                text("p0", TextRole.PARAGRAPH, "The housing is adapted.", null),
                text("n1", TextRole.PARAGRAPH, "25", null),
                text("n2", TextRole.PARAGRAPH, " 5 ", null),
                text("p1", TextRole.PARAGRAPH, "114 年失業率 3.4%。", null),
                text("n3", TextRole.PARAGRAPH, "2024", null)));

        ChunkResult r = chunker.chunk(doc);

        assertThat(r.chunks()).flatExtracting(Chunk::blockIds).containsExactly("p0", "p1", "n3");
        assertThat(r.skipped()).extracting(SkippedBlock::blockId).containsExactly("n1", "n2");
        assertThat(r.skipped()).extracting(SkippedBlock::reason).containsOnly("孤立數字（頁碼／行號）");
    }

    /** 結尾只剩標題、沒有內文時，標題仍自成一塊，不得遺漏。 */
    @Test
    void trailingHeadingIsNotDropped() {
        UnifiedDoc doc = doc(page(1, text("h", TextRole.SECTION_HEADER, "附錄", 1)));

        assertThat(chunker.chunk(doc).chunks()).singleElement().extracting(Chunk::blockIds).isEqualTo(List.of("h"));
    }

    /** 標題在頁尾、正文從下一頁開始（報告常見）：標題自成一塊留在原頁，溯源頁碼正確。 */
    @Test
    void headingAtPageEndStaysOnItsOwnPage() {
        UnifiedDoc doc = doc(
                page(1, text("p0", TextRole.PARAGRAPH, "前文。", null),
                        text("h", TextRole.SECTION_HEADER, "二、失業", 1)),
                page(2, text("p1", TextRole.PARAGRAPH, "失業者 40.4 萬人。", null)));

        List<Chunk> chunks = chunker.chunk(doc).chunks();

        assertThat(chunks).extracting(Chunk::blockIds)
                .containsExactly(List.of("p0"), List.of("h"), List.of("p1"));
        assertThat(chunks).extracting(Chunk::pageFrom).containsExactly(1, 1, 2);
        // 下一頁的正文仍屬於該標題
        assertThat(chunks.get(2).headingPath()).containsExactly("二、失業");
    }

    @Test
    void embeddingTextPrefixesHeadingPath() {
        Chunk c = new Chunk(0, ChunkKind.TEXT, "內文", List.of("壹、就業", "（一）非典型"), 1, 1, List.of("p"));

        assertThat(c.embeddingText()).isEqualTo("壹、就業 > （一）非典型\n內文");
        assertThat(new Chunk(0, ChunkKind.TEXT, "內文", List.of(), 1, 1, List.of("p")).embeddingText()).isEqualTo("內文");
    }

    /** 覆蓋率檢查：有 Block 既不在切塊也不在略過清單即失敗。 */
    @Test
    void coverageCheckFailsOnMissingBlock() {
        UnifiedDoc doc = doc(page(1, text("p", TextRole.PARAGRAPH, "內文。", null), text("q", TextRole.PARAGRAPH, "第二段。", null)));
        ChunkResult partial = new ChunkResult(
                List.of(new Chunk(0, ChunkKind.TEXT, "內文。", List.of(), 1, 1, List.of("p"))), List.of());

        assertThatThrownBy(() -> StructuralChunker.verifyCoverage(doc, partial))
                .isInstanceOf(ChunkCoverageException.class)
                .hasMessageContaining("q");
    }

    /** 真實樣本（勞動統計 p16-17，Docling 解析）：全部 Block 都被涵蓋，表格附註併入表格。 */
    @Test
    void realDocumentIsFullyCovered() throws IOException {
        UnifiedDoc doc;
        try (InputStream in = getClass().getResourceAsStream("/fixtures/p16-17-unifieddoc.json")) {
            doc = UnifiedDocJson.read(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }

        ChunkResult r = new StructuralChunker(ChunkerOptions.defaults()).chunk(doc);

        StructuralChunker.verifyCoverage(doc, r);
        assertThat(r.chunks()).anySatisfy(c -> {
            assertThat(c.kind()).isEqualTo(ChunkKind.TABLE);
            // 表名重複的 CAPTION 與「註：」附註都併入表格切塊
            assertThat(c.blockIds()).containsExactly("#/tables/0", "#/texts/1", "#/texts/2");
            assertThat(c.content()).contains("註：1.");
        });
        assertThat(r.chunks()).allSatisfy(c -> assertThat(c.content()).isNotBlank());
        assertThat(r.skipped()).extracting(SkippedBlock::reason).doesNotContain("未知");
    }

    // ---- 測試資料 ----

    private static UnifiedDoc doc(Page... pages) {
        return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "t.pdf", "sha", new EngineInfo("test", "1"),
                java.time.Instant.EPOCH, List.of(pages));
    }

    private static Page page(int no, Block... blocks) {
        List<Block> list = new ArrayList<>();
        for (Block b : blocks) {
            list.add(withPage(b, no));
        }
        return new Page(no, null, null, list);
    }

    /** 測試資料的 Block 頁碼統一由 page() 決定。 */
    private static Block withPage(Block b, int no) {
        return switch (b) {
            case TextBlock t -> new TextBlock(t.id(), no, null, t.furniture(), t.role(), t.text(), t.level());
            case TableBlock t -> new TableBlock(t.id(), no, null, false, t.numRows(), t.numCols(), t.cells(), t.caption(), null);
            case ImageBlock i -> new ImageBlock(i.id(), no, null, false, null, null, i.sourceRef(), i.caption());
        };
    }

    private static TextBlock text(String id, TextRole role, String text, Integer level) {
        return new TextBlock(id, 1, null, false, role, text, level);
    }

    private static TableBlock table(String id, String caption) {
        return new TableBlock(id, 1, null, false, 2, 1, List.of(
                new TableCell(0, 0, 1, 1, "項目", true, false),
                new TableCell(1, 0, 1, 1, "人數", false, false)), caption, null);
    }

    private static ImageBlock image(String id, String caption) {
        return new ImageBlock(id, 1, null, false, null, null, "img/" + id + ".png", caption);
    }
}
