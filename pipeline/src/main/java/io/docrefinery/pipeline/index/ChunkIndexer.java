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
        List<Chunk> chunks = result.chunks();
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
