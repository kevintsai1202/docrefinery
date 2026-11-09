package io.docrefinery.mcp.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.mcp.agent.QueryModels.QuestionType;
import io.docrefinery.pipeline.retrieval.RetrievalModels;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 補資料步驟：查表格事實只給數字題、趨勢題；圖譜補文件與問題類型無關，由圖譜自己的觸發條件決定
 * （設定 query.actions.graph 的說明：問題提到多個地區或年度時補代表文件）。
 */
class QueryAgentEnrichTest {

    /** 假的 ports：記下呼叫了哪些步驟，其餘回空。 */
    private static final class FakePorts implements QueryAgentPorts {
        final List<String> calls = new ArrayList<>();

        @Override public QuestionType questionType(String question) { return QuestionType.SECTION; }
        @Override public boolean actionEnabled(UUID projectId, String action) { return true; }
        @Override public Optional<QueryModels.Clarification> missingCondition(UUID p, String q, QuestionType t, Set<String> a) {
            return Optional.empty();
        }
        @Override public Strategy strategy(UUID projectId, QuestionType type, String override) { return null; }
        @Override public RetrievalModels.Result retrieve(UUID p, String q, io.docrefinery.pipeline.retrieval.RetrievalOptions o) {
            return null;
        }
        @Override public Facts facts(UUID projectId, String question, Map<String, String> answers) {
            calls.add("facts");
            return new Facts(Optional.empty(), "沒有事實");
        }
        @Override public GraphContexts graph(UUID projectId, String question) {
            calls.add("graph");
            return new GraphContexts(List.of(), "節點 [2023, 2024] → 0 份文件摘要");
        }
        @Override public Generated generate(UUID runId, String question, List<RetrievalModels.Context> contexts) {
            return null;
        }
        @Override public long startStep(UUID runId, String action, String label) { return 1; }
        @Override public void finishStep(long stepId, String status, Object detail) { }
        @Override public void plan(UUID runId, String questionType, String strategy) { }
    }

    /** 某類型問題、檢索有結果時的 Retrieved。 */
    private static QueryModels.Retrieved retrieved(QuestionType type) {
        QueryModels.QueryRequest req = new QueryModels.QueryRequest(UUID.randomUUID(), UUID.randomUUID(), "比較 112 與 113 年", Map.of(), null);
        QueryModels.QuestionAnalysis a = new QueryModels.QuestionAnalysis(req, req.question(), type, null);
        QueryModels.StrategyChoice c = new QueryModels.StrategyChoice(a, "section", null, "");
        RetrievalModels.Context ctx = new RetrievalModels.Context("TEXT", UUID.randomUUID(), "a.pdf", 1, 1, "章", "內容", 10);
        RetrievalModels.Result r = new RetrievalModels.Result("q", List.of(), List.of(), null, List.of(ctx), 10, List.of());
        return new QueryModels.Retrieved(c, r);
    }

    @Test
    void 章節說明題不查表格事實但仍走圖譜() {
        FakePorts ports = new FakePorts();
        QueryModels.Enriched e = new QueryAgent(ports).enrich(retrieved(QuestionType.SECTION));
        assertThat(ports.calls).containsExactly("graph");
        assertThat(e.note()).contains("不查表格事實").contains("節點");
    }

    @Test
    void 數字題兩者都查() {
        FakePorts ports = new FakePorts();
        new QueryAgent(ports).enrich(retrieved(QuestionType.FACT));
        assertThat(ports.calls).containsExactly("facts", "graph");
    }
}
