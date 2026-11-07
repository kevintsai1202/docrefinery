package io.docrefinery.pipeline.search;

import io.docrefinery.core.embedding.TextEmbedder;
import io.docrefinery.storage.chunk.ChunkHit;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import io.docrefinery.storage.chunk.SearchScope;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 雙軌檢索（GraphRAG 規劃 9.2）：向量與關鍵字各撈候選，以切塊 id 去重合併。
 * 排序：兩軌都命中（依向量名次）→ 只有向量命中 → 只有關鍵字命中；最後截斷到 k。
 * 規則由程式確定性執行；之後加 Jev rerank 時接在合併之後、截斷之前。
 */
public class HybridSearch {

    private final TextEmbedder embedder;
    private final DocumentChunkStore store;
    /** 每一軌撈的候選數。 */
    private final java.util.function.IntSupplier candidates;

    public HybridSearch(TextEmbedder embedder, DocumentChunkStore store, int candidates) {
        this(embedder, store, () -> candidates);
    }

    /** 候選數每次查詢時讀取（可在設定頁調整）。 */
    public HybridSearch(TextEmbedder embedder, DocumentChunkStore store, java.util.function.IntSupplier candidates) {
        this.embedder = embedder;
        this.store = store;
        this.candidates = candidates;
    }

    /**
     * 在指定範圍內查詢；空白查詢回傳空清單。同一切塊被多份文件共用時以切塊 id 去重（保留第一筆）。
     */
    public List<SearchResult> search(SearchScope scope, String query, int k) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String q = query.strip();
        int n = candidates.getAsInt();
        List<ChunkHit> vector = store.searchVector(scope, embedder.embedQuery(q), n);
        List<ChunkHit> keyword = store.searchKeyword(scope, q, n);

        Map<UUID, ChunkHit> keywordById = new LinkedHashMap<>();
        keyword.forEach(h -> keywordById.putIfAbsent(h.id(), h));
        List<SearchResult> both = new ArrayList<>();
        List<SearchResult> vectorOnly = new ArrayList<>();
        Map<UUID, Boolean> seen = new LinkedHashMap<>();
        for (ChunkHit h : vector) {
            if (seen.putIfAbsent(h.id(), true) != null) {
                continue;
            }
            if (keywordById.containsKey(h.id())) {
                both.add(new SearchResult(h, true, true));
            } else {
                vectorOnly.add(new SearchResult(h, true, false));
            }
        }
        List<SearchResult> merged = new ArrayList<>(both);
        merged.addAll(vectorOnly);
        for (ChunkHit h : keywordById.values()) {
            if (seen.putIfAbsent(h.id(), true) == null) {
                merged.add(new SearchResult(h, false, true));
            }
        }
        return merged.size() <= k ? merged : List.copyOf(merged.subList(0, k));
    }
}
