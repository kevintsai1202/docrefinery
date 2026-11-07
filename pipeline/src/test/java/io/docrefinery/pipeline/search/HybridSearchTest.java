package io.docrefinery.pipeline.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.docrefinery.core.embedding.TextEmbedder;
import io.docrefinery.storage.chunk.ChunkHit;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import io.docrefinery.storage.chunk.SearchScope;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 雙軌檢索合併（規劃 9.2）：兩軌都命中者排前，其次向量、再其次關鍵字；以切塊 id 去重、截斷到 k。
 * 合併規則由程式確定性執行，不交給 LLM。
 */
class HybridSearchTest {

    private final DocumentChunkStore store = mock(DocumentChunkStore.class);
    private final TextEmbedder embedder = mock(TextEmbedder.class);
    private final HybridSearch search = new HybridSearch(embedder, store, 50);

    private final ChunkHit a = hit("a");
    private final ChunkHit b = hit("b");
    private final ChunkHit c = hit("c");
    private final ChunkHit d = hit("d");

    @Test
    void bothTracksFirstThenVectorThenKeyword() {
        when(embedder.embedQuery("失業")).thenReturn(new float[] {1});
        when(store.searchVector(eq(SearchScope.tenant("default")), any(), eq(50))).thenReturn(List.of(a, b, c));
        when(store.searchKeyword(SearchScope.tenant("default"), "失業", 50)).thenReturn(List.of(d, c));

        List<SearchResult> r = search.search(SearchScope.tenant("default"), "失業", 10);

        assertThat(r).extracting(x -> x.hit().id()).containsExactly(c.id(), a.id(), b.id(), d.id());
        assertThat(r.getFirst().vectorHit()).isTrue();
        assertThat(r.getFirst().keywordHit()).isTrue();
        assertThat(r.get(3).vectorHit()).isFalse();
    }

    @Test
    void truncatesToK() {
        when(embedder.embedQuery(any())).thenReturn(new float[] {1});
        when(store.searchVector(any(), any(), anyInt())).thenReturn(List.of(a, b, c));
        when(store.searchKeyword(any(), any(), anyInt())).thenReturn(List.of());

        assertThat(search.search(SearchScope.tenant("default"), "x", 2)).extracting(x -> x.hit().id()).containsExactly(a.id(), b.id());
    }

    /** 空白查詢不打 API、不查資料庫。 */
    @Test
    void blankQueryReturnsEmpty() {
        assertThat(search.search(SearchScope.tenant("default"), "  ", 5)).isEmpty();
    }

    private static ChunkHit hit(String name) {
        return new ChunkHit(UUID.nameUUIDFromBytes(name.getBytes()), UUID.randomUUID(), "t.pdf", 0, "TEXT", name,
                List.of(), 1, 1, List.of("#/texts/0"), 0.5, UUID.randomUUID(), null);
    }
}
