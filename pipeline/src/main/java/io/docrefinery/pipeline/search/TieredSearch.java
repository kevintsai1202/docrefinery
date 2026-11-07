package io.docrefinery.pipeline.search;

import io.docrefinery.llm.audit.CorrelationIds;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.storage.chunk.SearchScope;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 多層檢索（GraphRAG 規劃 9.2）：專案＋議題 → 專案 → 全庫，由窄到寬，結果足夠就停，最後才查全庫。
 * 每層都是雙軌（向量＋關鍵字）；跨層以切塊 id 去重；合併後以 Jev 重排前幾筆，但只在同層內調整順序，
 * 窄範圍的結果永遠排在寬範圍之前。規則由程式確定性執行，不交給 LLM。
 */
public class TieredSearch {

    private final HybridSearch hybrid;
    /** 可為 null（沒有 Jev 金鑰時不重排）。 */
    private final JevClient jev;
    private final SearchOptions options;

    public TieredSearch(HybridSearch hybrid, JevClient jev, SearchOptions options) {
        this.hybrid = hybrid;
        this.jev = jev;
        this.options = options;
    }

    /**
     * 查詢。
     *
     * @param projectId 專案；null 只查全庫
     * @param topics    議題；空表示不限議題（須搭配專案）
     * @param k         回傳筆數上限，也是每層撈的筆數
     */
    public List<TieredResult> search(String tenantId, String query, UUID projectId, List<String> topics, int k) {
        return search(tenantId, query, projectId, topics, k, options);
    }

    /** 查詢（選項由呼叫端依專案設定傳入）。 */
    public List<TieredResult> search(String tenantId, String query, UUID projectId, List<String> topics, int k,
            SearchOptions options) {
        List<Level> levels = new ArrayList<>();
        if (projectId != null && topics != null && !topics.isEmpty()) {
            levels.add(new Level(Tier.PROJECT_TOPICS, SearchScope.topics(tenantId, projectId, topics)));
        }
        if (projectId != null) {
            levels.add(new Level(Tier.PROJECT, SearchScope.project(tenantId, projectId)));
        }
        levels.add(new Level(Tier.TENANT, SearchScope.tenant(tenantId)));

        List<TieredResult> collected = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (Level level : levels) {
            for (SearchResult r : hybrid.search(level.scope(), query, k)) {
                if (seen.add(r.hit().id())) {
                    collected.add(new TieredResult(r, level.tier(), null));
                }
            }
            if (enough(collected, options)) {
                break;
            }
        }
        List<TieredResult> ranked = rerank(query, projectId, collected, options);
        return ranked.size() <= k ? ranked : List.copyOf(ranked.subList(0, k));
    }

    /** 足夠：筆數達 minHits，且向量軌道的最高相似度達 minScore。 */
    private static boolean enough(List<TieredResult> collected, SearchOptions options) {
        double bestVector = collected.stream().filter(t -> t.result().vectorHit())
                .mapToDouble(t -> t.result().hit().score()).max().orElse(0);
        return collected.size() >= options.minHits() && bestVector >= options.minScore();
    }

    /** 前 rerankCandidates 筆送 Jev（一次批次）；只在同層內依相關度排序，層級順序不變。 */
    private List<TieredResult> rerank(String query, UUID projectId, List<TieredResult> list, SearchOptions options) {
        if (jev == null || !options.rerank() || list.isEmpty()) {
            return list;
        }
        int n = Math.min(options.rerankCandidates(), list.size());
        List<Double> scores = jev.relevance(query,
                list.subList(0, n).stream().map(t -> t.result().hit().content()).toList(),
                projectId == null ? null : CorrelationIds.project(projectId));
        List<TieredResult> scored = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            TieredResult t = list.get(i);
            scored.add(i < n ? new TieredResult(t.result(), t.tier(), scores.get(i)) : t);
        }
        // 穩定排序：先依層級，同層內有相關度者依相關度遞減，未重排者維持原順序排在後
        scored.sort(Comparator.comparing(TieredResult::tier)
                .thenComparing(t -> t.relevance() == null ? 1 : 0)
                .thenComparing(t -> t.relevance() == null ? 0 : -t.relevance()));
        return scored;
    }

    /** 一層的範圍。 */
    private record Level(Tier tier, SearchScope scope) {
    }
}
