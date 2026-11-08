package io.docrefinery.pipeline.index;

import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.embedding.TextEmbedder;
import io.docrefinery.llm.audit.CorrelationIds;
import io.docrefinery.llm.chat.AiCallContext;
import io.docrefinery.pipeline.chunk.Chunk;
import io.docrefinery.pipeline.chunk.ChunkResult;
import io.docrefinery.pipeline.chunk.StructuralChunker;
import io.docrefinery.storage.chunk.ChunkRow;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 一份解析結果的切塊入庫：切塊（含覆蓋率檢查）→ 向量化 → 整批取代並標記 INDEXED。
 * 呼叫端負責領取文件與失敗時標記 FAILED；本類別不開資料庫交易，向量 API 呼叫不會卡在交易裡。
 */
public class ChunkIndexer {

    /** 切塊器（每次建索引時取得：切塊參數可在設定頁調整）。 */
    private final java.util.function.Supplier<StructuralChunker> chunker;
    private final TextEmbedder embedder;
    private final DocumentChunkStore store;

    public ChunkIndexer(StructuralChunker chunker, TextEmbedder embedder, DocumentChunkStore store) {
        this(() -> chunker, embedder, store);
    }

    public ChunkIndexer(java.util.function.Supplier<StructuralChunker> chunker, TextEmbedder embedder,
            DocumentChunkStore store) {
        this.chunker = chunker;
        this.embedder = embedder;
        this.store = store;
    }

    /** 解析結果 id → 圖表數據（圖片 Block id → 文字）；null 表示不附。 */
    private java.util.function.Function<UUID, java.util.Map<String, String>> charts;

    /** 建索引時圖片切塊附上圖表轉出的數據（向量才含圖上的數值與類別）。 */
    public ChunkIndexer withCharts(java.util.function.Function<UUID, java.util.Map<String, String>> charts) {
        this.charts = charts;
        return this;
    }

    /** 圖片切塊後附「圖表數據：」（格式與 FullTableContent.withCharts 相同，摘要與檢索不會重複附加）。 */
    static List<Chunk> withCharts(List<Chunk> chunks, java.util.Map<String, String> charts) {
        if (charts.isEmpty()) {
            return chunks;
        }
        List<Chunk> out = new ArrayList<>(chunks.size());
        for (Chunk c : chunks) {
            if (c.kind() != io.docrefinery.pipeline.chunk.ChunkKind.IMAGE) {
                out.add(c);
                continue;
            }
            StringBuilder content = new StringBuilder(c.content());
            for (String id : c.blockIds()) {
                String data = charts.get(id);
                if (data != null && content.indexOf(data) < 0) {
                    content.append("\n\n圖表數據：\n").append(data);
                }
            }
            out.add(content.length() == c.content().length() ? c : new Chunk(c.ordinal(), c.kind(),
                    content.toString(), c.headingPath(), c.pageFrom(), c.pageTo(), c.blockIds()));
        }
        return out;
    }

    /**
     * 建立索引。
     *
     * @return 切塊數
     * @throws IllegalStateException 向量模型維度與資料表不符（在呼叫向量 API 之前檢查）
     */
    public int index(UUID parsedDocumentId, String tenantId, UnifiedDoc doc, Instant now) {
        if (embedder.dimensions() != DocumentChunkStore.DIMENSIONS) {
            throw new IllegalStateException("向量模型 " + embedder.modelId() + " 維度 " + embedder.dimensions()
                    + " 與資料表 vector(" + DocumentChunkStore.DIMENSIONS + ") 不符");
        }
        ChunkResult result = chunker.get().chunk(doc);
        List<Chunk> chunks = withCharts(result.chunks(),
                charts == null ? java.util.Map.of() : charts.apply(parsedDocumentId));
        // 在「index／解析結果 id」情境下呼叫向量 API，稽核紀錄才查得到是哪份文件
        List<float[]> vectors = chunks.isEmpty() ? List.of()
                : AiCallContext.call("index", CorrelationIds.parsed(parsedDocumentId),
                        () -> embedder.embedDocuments(chunks.stream().map(Chunk::embeddingText).toList()));
        List<ChunkRow> rows = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            Chunk c = chunks.get(i);
            rows.add(new ChunkRow(c.ordinal(), c.kind().name(), c.content(), c.headingPath(), c.pageFrom(),
                    c.pageTo(), c.blockIds(), vectors.get(i)));
        }
        store.replaceChunks(parsedDocumentId, tenantId, rows, embedder.modelId(), now);
        return rows.size();
    }
}
