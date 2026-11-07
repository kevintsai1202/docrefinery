package io.docrefinery.pipeline.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.storage.chunk.ChunkHit;
import io.docrefinery.storage.chunk.SearchScope;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 多層檢索：專案＋議題 → 專案 → 全庫，結果足夠就停；跨層以切塊 id 去重；Jev 重排只在同層內調整順序。
 */
class TieredSearchTest {

    private static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-0000000000bb");
    private final HybridSearch hybrid = mock(HybridSearch.class);
    private final SearchOptions options = new SearchOptions(3, 0.5, true, 20);

    private final SearchScope topicScope = SearchScope.topics("default", PROJECT, List.of("交通"));
    private final SearchScope projectScope = SearchScope.project("default", PROJECT);
    private final SearchScope tenantScope = SearchScope.tenant("default");

    @Test
    void stopsAtFirstTierWhenEnough() {
        when(hybrid.search(topicScope, "捷運", 10)).thenReturn(List.of(vec("a", 0.9), vec("b", 0.8), vec("c", 0.7)));

        List<TieredResult> r = new TieredSearch(hybrid, null, options).search("default", "捷運", PROJECT, List.of("交通"), 10);

        assertThat(r).extracting(TieredResult::tier).containsOnly(Tier.PROJECT_TOPICS);
        verify(hybrid, never()).search(eq(projectScope), anyString(), anyInt());
    }

    /** 筆數不足 → 往下一層；跨層去重；全庫結果保留所屬專案（標示來自其他專案）。 */
    @Test
    void widensWhenTooFewAndDedupes() {
        when(hybrid.search(topicScope, "捷運", 10)).thenReturn(List.of(vec("a", 0.9)));
        when(hybrid.search(projectScope, "捷運", 10)).thenReturn(List.of(vec("a", 0.9), vec("b", 0.6)));
        when(hybrid.search(tenantScope, "捷運", 10)).thenReturn(List.of(vec("b", 0.6), other("x", 0.95)));

        List<TieredResult> r = new TieredSearch(hybrid, null, options).search("default", "捷運", PROJECT, List.of("交通"), 10);

        assertThat(r).extracting(x -> x.result().hit().content()).containsExactly("a", "b", "x");
        assertThat(r).extracting(TieredResult::tier).containsExactly(Tier.PROJECT_TOPICS, Tier.PROJECT, Tier.TENANT);
        assertThat(r.get(2).result().hit().projectId()).isEqualTo(OTHER);
        assertThat(r).allSatisfy(x -> assertThat(x.relevance()).isNull());
    }

    /** 筆數夠但最高向量相似度太低 → 往下一層（只看向量分數，關鍵字分數尺度不同）。 */
    @Test
    void widensWhenBestVectorScoreTooLow() {
        when(hybrid.search(projectScope, "長照", 10)).thenReturn(List.of(vec("a", 0.3), vec("b", 0.2),
                keyword("c", 0.99)));
        when(hybrid.search(tenantScope, "長照", 10)).thenReturn(List.of(other("x", 0.8)));

        List<TieredResult> r = new TieredSearch(hybrid, null, options).search("default", "長照", PROJECT, List.of(), 10);

        assertThat(r).extracting(TieredResult::tier).containsExactly(Tier.PROJECT, Tier.PROJECT, Tier.PROJECT,
                Tier.TENANT);
        verify(hybrid, never()).search(eq(topicScope), anyString(), anyInt());
    }

    @Test
    void noProjectSearchesTenantOnly() {
        when(hybrid.search(tenantScope, "x", 5)).thenReturn(List.of(vec("a", 0.9)));

        assertThat(new TieredSearch(hybrid, null, options).search("default", "x", null, List.of(), 5))
                .extracting(TieredResult::tier).containsExactly(Tier.TENANT);
    }

    /** Jev 重排：只送前 rerankCandidates 筆，一次呼叫；只在同層內依相關度排序，窄範圍仍在前。 */
    @Test
    @SuppressWarnings("unchecked")
    void rerankReordersWithinTierOnlyAndIsCapped() {
        JevClient jev = mock(JevClient.class);
        when(hybrid.search(topicScope, "捷運", 10)).thenReturn(List.of(vec("a", 0.9)));
        when(hybrid.search(projectScope, "捷運", 10)).thenReturn(List.of(vec("b", 0.6), vec("c", 0.55)));
        when(hybrid.search(tenantScope, "捷運", 10)).thenReturn(List.of(other("x", 0.95)));
        when(jev.relevance(eq("捷運"), anyList(), any())).thenReturn(List.of(0.2, 0.1, 0.9));

        List<TieredResult> r = new TieredSearch(hybrid, jev, new SearchOptions(5, 0.5, true, 3))
                .search("default", "捷運", PROJECT, List.of("交通"), 10);

        ArgumentCaptor<List<String>> sent = ArgumentCaptor.forClass(List.class);
        verify(jev, times(1)).relevance(eq("捷運"), sent.capture(), eq("project:" + PROJECT));
        assertThat(sent.getValue()).containsExactly("a", "b", "c");
        // 第 2 層 b、c 依相關度重排為 c、b；未送重排的 x 相關度為 null，仍在最後
        assertThat(r).extracting(x -> x.result().hit().content()).containsExactly("a", "c", "b", "x");
        assertThat(r.get(1).relevance()).isEqualTo(0.9);
        assertThat(r.get(3).relevance()).isNull();
    }

    @Test
    void truncatesToK() {
        when(hybrid.search(tenantScope, "x", 2)).thenReturn(List.of(vec("a", 0.9), vec("b", 0.8), vec("c", 0.7)));

        assertThat(new TieredSearch(hybrid, null, options).search("default", "x", null, List.of(), 2)).hasSize(2);
    }

    private static SearchResult vec(String content, double score) {
        return new SearchResult(hit(content, score, PROJECT), true, false);
    }

    private static SearchResult keyword(String content, double score) {
        return new SearchResult(hit(content, score, PROJECT), false, true);
    }

    private static SearchResult other(String content, double score) {
        return new SearchResult(hit(content, score, OTHER), true, false);
    }

    private static ChunkHit hit(String content, double score, UUID project) {
        return new ChunkHit(UUID.nameUUIDFromBytes(content.getBytes()), UUID.randomUUID(), "t.pdf", 0, "TEXT", content,
                List.of(), 1, 1, List.of("#/texts/0"), score, UUID.randomUUID(), project);
    }
}
