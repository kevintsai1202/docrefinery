package io.docrefinery.pipeline.digest;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.pipeline.chunk.Chunk;
import io.docrefinery.pipeline.chunk.ChunkerOptions;
import io.docrefinery.pipeline.chunk.StructuralChunker;
import io.docrefinery.storage.chunk.ChunkDigestStore.DigestChunk;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 摘要用的表格完整內容：只有結構的表格切塊換成含數值的內容，其他切塊不變。 */
class FullTableContentTest {

    @Test
    void replacesStructureOnlyTableWithValues() {
        TableBlock t = new TableBlock("t1", 1, null, false, 2, 2, List.of(
                new TableCell(0, 0, 1, 1, "", true, false), new TableCell(0, 1, 1, 1, "114年", true, false),
                new TableCell(1, 0, 1, 1, "男性 (千人)", false, true), new TableCell(1, 1, 1, 1, "443", false, false)),
                "表1 非典型工作者人數", null);
        UnifiedDoc doc = new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "t.pdf", "sha", new EngineInfo("test", "1"),
                java.time.Instant.EPOCH, List.of(new Page(1, null, null, List.of(t))));
        ChunkerOptions summaryOnly = new ChunkerOptions(800, ChunkerOptions.DEFAULT_TABLE_NOTE_PREFIXES, true);
        Chunk stored = new StructuralChunker(summaryOnly).chunk(doc).chunks().getFirst();
        assertThat(stored.content()).doesNotContain("443");

        DigestChunk table = new DigestChunk(UUID.randomUUID(), 0, "TABLE", stored.content(), List.of(), 1, 1,
                stored.blockIds());
        DigestChunk text = new DigestChunk(UUID.randomUUID(), 1, "TEXT", "正文", List.of(), 1, 1, List.of("x"));
        List<DigestChunk> out = FullTableContent.apply(List.of(table, text), doc, summaryOnly);

        assertThat(out.get(0).content()).contains("443").contains("男性");
        assertThat(out.get(0).id()).isEqualTo(table.id());
        assertThat(out.get(1)).isEqualTo(text);
    }

    /** 圖片切塊附上圖表轉出的數據（一張圖多個圖表的 id「#/pictures/0#1」已在呼叫端合併到圖片 id）。 */
    @Test
    void imageChunksGetChartData() {
        java.util.UUID id = java.util.UUID.randomUUID();
        DigestChunk image = new DigestChunk(id, 3, "IMAGE", "圖1 就業服務需求（長條圖）", java.util.List.of("一"), 2, 2,
                java.util.List.of("#/pictures/0"));
        DigestChunk text = new DigestChunk(java.util.UUID.randomUUID(), 4, "TEXT", "說明", java.util.List.of("一"), 2,
                2, java.util.List.of("#/texts/5"));

        java.util.List<DigestChunk> out = FullTableContent.withCharts(java.util.List.of(image, text),
                java.util.Map.of("#/pictures/0", "- 全體｜占比：32.5"));

        assertThat(out.get(0).content()).startsWith("圖1 就業服務需求").contains("圖表數據：\n- 全體｜占比：32.5");
        assertThat(out.get(1)).isSameAs(text);
        assertThat(FullTableContent.withCharts(java.util.List.of(image), java.util.Map.of()).get(0)).isSameAs(image);
    }
}
