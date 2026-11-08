package io.docrefinery.mcp.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.pipeline.retrieval.RetrievalModels;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 檢索命中明細：沒有重排分數也沒有向量分數（只靠關鍵字命中）時，score 為 null 而不是 NPE。 */
class QueryAgentHitsTest {

    /** 建一筆命中。 */
    private static RetrievalModels.Scored hit(double vector, double rerank) {
        RetrievalModels.Candidate c = new RetrievalModels.Candidate(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "a.pdf", 0, "TEXT", "內容", List.of("章"), 1, 1, List.of(), Set.of("keyword"),
                vector);
        return new RetrievalModels.Scored(c, rerank, Double.NaN);
    }

    @Test
    void 分數都沒有時為null() {
        RetrievalModels.Result r = new RetrievalModels.Result("q", List.of(), List.of(
                hit(Double.NaN, Double.NaN), hit(0.7, Double.NaN), hit(0.7, 0.9)), null, List.of(), 0, List.of());
        List<Map<String, Object>> out = QueryAgent.hits(r);
        assertThat(out).extracting(m -> m.get("score")).containsExactly(null, 0.7, 0.9);
    }
}
