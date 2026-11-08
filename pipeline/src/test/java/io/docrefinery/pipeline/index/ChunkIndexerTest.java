package io.docrefinery.pipeline.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.embedding.TextEmbedder;
import io.docrefinery.pipeline.chunk.ChunkerOptions;
import io.docrefinery.pipeline.chunk.StructuralChunker;
import io.docrefinery.storage.chunk.ChunkRow;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 切塊 → 向量化 → 整批寫入。
 */
class ChunkIndexerTest {

    private static final Instant NOW = Instant.parse("2026-11-06T00:00:00Z");
    private final DocumentChunkStore store = mock(DocumentChunkStore.class);
    private final RecordingEmbedder embedder = new RecordingEmbedder(DocumentChunkStore.DIMENSIONS);
    private final ChunkIndexer indexer = new ChunkIndexer(new StructuralChunker(ChunkerOptions.defaults()), embedder,
            store);

    @Test
    @SuppressWarnings("unchecked")
    void chunksEmbedsHeadingPathAndReplaces() {
        UUID docId = UUID.randomUUID();
        UnifiedDoc doc = doc(new TextBlock("h", 1, null, false, TextRole.SECTION_HEADER, "壹、就業", 1),
                new TextBlock("p", 1, null, false, TextRole.PARAGRAPH, "非典型工作者 79.9 萬人。", null));

        int count = indexer.index(docId, "default", doc, NOW);

        assertThat(count).isEqualTo(1);
        // 送去向量化的是「標題路徑 + 內容」
        assertThat(embedder.documents).singleElement().asString().startsWith("壹、就業\n");
        ArgumentCaptor<List<ChunkRow>> rows = ArgumentCaptor.forClass(List.class);
        verify(store).replaceChunks(eq(docId), eq("default"), rows.capture(), eq("fake:test"), eq(NOW));
        ChunkRow r = rows.getValue().getFirst();
        assertThat(r.kind()).isEqualTo("TEXT");
        assertThat(r.blockIds()).containsExactly("h", "p");
        assertThat(r.pageFrom()).isEqualTo(1);
        assertThat(r.embedding()).hasSize(DocumentChunkStore.DIMENSIONS);
        // 向量化在「index／解析結果 id」情境下呼叫，稽核紀錄才查得到是哪份文件
        assertThat(embedder.correlationIds).containsExactly("parsed:" + docId);
    }

    /** 只有頁首頁尾的文件：不呼叫向量 API，仍標記完成（0 個切塊）。 */
    /** 圖表轉數據：圖片切塊附上圖表數據再向量化，向量搜尋才找得到圖上的數值與類別。 */
    @Test
    void imageChunksIncludeChartDataBeforeEmbedding() {
        UUID docId = UUID.randomUUID();
        UnifiedDoc doc = doc(new io.docrefinery.core.doc.ImageBlock("#/pictures/0", 1, null, false, "image/png", null,
                "key", "圖1 薪資期望（長條圖）"));
        ChunkIndexer withCharts = new ChunkIndexer(new StructuralChunker(ChunkerOptions.defaults()), embedder, store)
                .withCharts(id -> java.util.Map.of("#/pictures/0", "- 男｜有提出：29.9"));

        withCharts.index(docId, "default", doc, NOW);

        assertThat(embedder.documents).singleElement().asString().contains("圖1 薪資期望")
                .contains("圖表數據：\n- 男｜有提出：29.9");
    }

    @Test
    void documentWithoutChunksSkipsEmbedding() {
        UnifiedDoc doc = doc(new TextBlock("f", 1, null, true, TextRole.PAGE_HEADER, "(4)", null));

        assertThat(indexer.index(UUID.randomUUID(), "default", doc, NOW)).isZero();
        assertThat(embedder.documents).isEmpty();
        verify(store).replaceChunks(any(), eq("default"), eq(List.of()), eq("fake:test"), eq(NOW));
    }

    /** 向量模型維度與資料表不符：在呼叫向量 API 之前就拒絕（避免花錢後才在入庫失敗）。 */
    @Test
    void rejectsEmbedderWithWrongDimensions() {
        ChunkIndexer wrong = new ChunkIndexer(new StructuralChunker(ChunkerOptions.defaults()),
                new RecordingEmbedder(2048), store);
        UnifiedDoc doc = doc(new TextBlock("p", 1, null, false, TextRole.PARAGRAPH, "內文。", null));

        assertThatThrownBy(() -> wrong.index(UUID.randomUUID(), "default", doc, NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("2048").hasMessageContaining("1024");
        verify(store, never()).replaceChunks(any(), any(), anyList(), any(), any());
    }

    private static UnifiedDoc doc(io.docrefinery.core.doc.Block... blocks) {
        return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "t.pdf", "sha", new EngineInfo("test", "1"),
                Instant.EPOCH, List.of(new Page(1, null, null, List.of(blocks))));
    }

    /** 記錄輸入、回傳固定維度向量的假向量模型。 */
    static final class RecordingEmbedder implements TextEmbedder {
        final List<String> documents = new ArrayList<>();
        final List<String> correlationIds = new ArrayList<>();
        final int dims;

        RecordingEmbedder(int dims) {
            this.dims = dims;
        }

        @Override
        public String modelId() {
            return "fake:test";
        }

        @Override
        public int dimensions() {
            return dims;
        }

        @Override
        public List<float[]> embedDocuments(List<String> texts) {
            documents.addAll(texts);
            correlationIds.add(io.docrefinery.llm.chat.AiCallContext.current().correlationId());
            return texts.stream().map(t -> new float[dims]).toList();
        }

        @Override
        public float[] embedQuery(String query) {
            return new float[dims];
        }
    }
}
