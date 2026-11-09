package io.docrefinery.mcp.agent;

import com.embabel.agent.api.annotation.AchievesGoal;
import com.embabel.agent.api.annotation.Action;
import com.embabel.agent.api.annotation.Agent;
import io.docrefinery.mcp.agent.QueryModels.Clarification;
import io.docrefinery.mcp.agent.QueryModels.Enriched;
import io.docrefinery.mcp.agent.QueryModels.QueryOutcome;
import io.docrefinery.mcp.agent.QueryModels.QueryRequest;
import io.docrefinery.mcp.agent.QueryModels.QuestionAnalysis;
import io.docrefinery.mcp.agent.QueryModels.QuestionType;
import io.docrefinery.mcp.agent.QueryModels.Retrieved;
import io.docrefinery.mcp.agent.QueryModels.StrategyChoice;
import io.docrefinery.pipeline.retrieval.RetrievalModels;
import io.docrefinery.pipeline.retrieval.RetrievalOptions;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 查詢 agent（RAG 階段 4）：Embabel 依型別規劃路徑——
 * analyze → （缺條件）clarify → 反問；（不缺）chooseStrategy → retrieve → answer。
 * 每個 action 寫一筆執行紀錄（query_step），畫面以 SSE 即時顯示；action 可由設定關閉（query.actions.*）。
 * LLM 一律經 LLMGateway（遮罩、稽核），Embabel 只負責規劃與執行。
 */
@Agent(description = "依專案文件回答問題：判斷問題類型、選檢索策略、檢索、附引用回答；資訊不足時反問")
public class QueryAgent {

    /** 依賴（@Agent 為 Spring 元件，掃描即註冊；沒有向量模型時依賴不存在，呼叫時才報錯）。 */
    private final org.springframework.beans.factory.ObjectProvider<QueryAgentPorts> provider;
    /** 測試用：直接給依賴。 */
    private final QueryAgentPorts fixed;

    @org.springframework.beans.factory.annotation.Autowired
    public QueryAgent(org.springframework.beans.factory.ObjectProvider<QueryAgentPorts> provider) {
        this.provider = provider;
        this.fixed = null;
    }

    /** 直接給依賴（單元測試）。 */
    public QueryAgent(QueryAgentPorts ports) {
        this.provider = null;
        this.fixed = ports;
    }

    /** 判斷問題類型；把使用者對反問的補充併進問題。 */
    @Action(description = "判斷問題類型")
    public QuestionAnalysis analyze(QueryRequest request) {
        return step(request, "analyze", "判斷問題類型", () -> {
            String question = request.question();
            if (request.answers() != null && !request.answers().isEmpty()) {
                question = question + "（補充：" + String.join("；", request.answers().entrySet().stream()
                        .map(e -> label(e.getKey()) + "＝" + e.getValue()).toList()) + "）";
            }
            QuestionType type = ports().actionEnabled(request.projectId(), "analyze")
                    ? ports().questionType(question) : QuestionType.FACT;
            ports().plan(request.runId(), type.name(), null);
            // 缺條件只判斷一次，放在分析結果上（反問與選策略兩個分支共用）
            Clarification missing = ports().actionEnabled(request.projectId(), "clarify")
                    ? ports().missingCondition(request.projectId(), question, type,
                            request.answers() == null ? java.util.Set.of() : request.answers().keySet()).orElse(null)
                    : null;
            return new QuestionAnalysis(request, question, type, missing);
        }, a -> {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("type", a.type().name());
            d.put("question", a.question());
            d.put("missing", a.missing() == null ? "無" : a.missing().key());
            return d;
        });
    }

    /** 缺條件時產生反問；不缺回 null（關閉反問分支）。 */
    @Action(description = "取出要反問的條件")
    public Clarification checkConditions(QuestionAnalysis analysis) {
        return analysis.missing();
    }

    /** 反問（目標之一）。 */
    @AchievesGoal(description = "資訊不足，反問使用者")
    @Action(description = "反問")
    public QueryOutcome ask(Clarification clarification) {
        return QueryOutcome.clarify(clarification);
    }

    /** 依問題類型選檢索策略；缺條件時回 null（走反問分支）。 */
    @Action(description = "選擇檢索策略")
    public StrategyChoice chooseStrategy(QuestionAnalysis analysis) {
        QueryRequest r = analysis.request();
        if (analysis.missing() != null) {
            return null;
        }
        return step(r, "choose-strategy", "選擇檢索策略", () -> {
            QueryAgentPorts.Strategy s = ports().strategy(r.projectId(), analysis.type(), r.strategy());
            ports().plan(r.runId(), null, s.name());
            return new StrategyChoice(analysis, s.name(), s.options(), s.reason());
        }, c -> Map.of("strategy", c.name(), "reason", c.reason(), "filter", c.options().filter().name(),
                "expansion", c.options().expansion().name()));
    }

    /** 檢索。 */
    @Action(description = "檢索相關內容")
    public Retrieved retrieve(StrategyChoice choice) {
        QueryRequest r = choice.analysis().request();
        return step(r, "retrieve", "檢索（" + choice.name() + "）", () -> new Retrieved(choice,
                ports().retrieve(r.projectId(), choice.analysis().question(), choice.options())), x -> {
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("keywords", x.result().keywords());
                    d.put("expansion", x.result().expansion().name());
                    d.put("contexts", x.result().contexts().size());
                    d.put("tokens", x.result().totalTokens());
                    d.put("trace", x.result().trace());
                    d.put("hits", hits(x.result()));
                    d.put("items", items(x.result().contexts()));
                    return d;
                });
    }

    /**
     * 補表格事實（數字題、趨勢題）：依指標直接查全部文件、全部期間的數值。
     * 檢索結果為空時（且允許擴大）先以較寬的條件重查一次。
     */
    @Action(description = "補表格事實、必要時擴大檢索")
    public Enriched enrich(Retrieved retrieved) {
        StrategyChoice choice = retrieved.choice();
        QueryRequest r = choice.analysis().request();
        Retrieved current = retrieved;
        if (current.result().contexts().isEmpty() && ports().actionEnabled(r.projectId(), "broaden")) {
            Retrieved before = current;
            current = step(r, "broaden", "擴大檢索（不篩選、改看摘要）", () -> {
                RetrievalOptions o = choice.options();
                RetrievalOptions wide = new RetrievalOptions(o.keywords(), true, Math.max(0, o.vectorMinScore() - 0.05),
                        o.maxCandidates(), RetrievalOptions.Filter.NONE, o.jevThreshold(), o.rerankThreshold(),
                        o.rerankKeep(), RetrievalOptions.Expansion.SUMMARY, o.tokenBudget(), o.perDocument(),
                        o.multiDocThreshold());
                return new Retrieved(choice, ports().retrieve(r.projectId(), choice.analysis().question(), wide));
            }, x -> Map.of("contexts", x.result().contexts().size(), "tokens", x.result().totalTokens(),
                    "before", before.result().contexts().size()));
        }
        QuestionType type = choice.analysis().type();
        List<RetrievalModels.Context> extra = new java.util.ArrayList<>();
        List<String> notes = new java.util.ArrayList<>();
        // 表格事實只給數字題、趨勢題；圖譜補文件與問題類型無關，由圖譜自己的觸發條件（多個地區或年度）決定
        boolean factType = type == QuestionType.FACT || type == QuestionType.TREND;
        if (!factType) {
            notes.add("不查表格事實（" + type + "）");
        } else if (ports().actionEnabled(r.projectId(), "facts")) {
            QueryAgentPorts.Facts f = step(r, "facts", "查表格事實", () -> ports().facts(r.projectId(),
                    choice.analysis().question(),
                    choice.analysis().request().answers() == null ? Map.of() : choice.analysis().request().answers()),
                    x -> Map.of("tokens", x.context().map(RetrievalModels.Context::tokens).orElse(0), "note", x.note()));
            f.context().ifPresent(extra::add);
            notes.add(f.note());
        }
        if (ports().actionEnabled(r.projectId(), "graph")) {
            // 圖譜路線：多個地區或年度時，每個都補一份代表文件的摘要
            QueryAgentPorts.GraphContexts g = step(r, "graph", "依圖譜補代表文件",
                    () -> ports().graph(r.projectId(), choice.analysis().question()),
                    x -> Map.of("contexts", x.contexts().size(), "tokens",
                            x.contexts().stream().mapToInt(RetrievalModels.Context::tokens).sum(), "note", x.note(),
                            "items", items(x.contexts())));
            extra.addAll(g.contexts());
            notes.add(g.note());
        }
        return new Enriched(current, extra, String.join("；", notes));
    }

    /** 依檢索內容與表格事實回答（目標之一）。 */
    @AchievesGoal(description = "依文件內容回答並附引用")
    @Action(description = "生成回答")
    public QueryOutcome answer(Enriched enriched) {
        Retrieved retrieved = enriched.retrieved();
        QueryRequest r = retrieved.choice().analysis().request();
        List<RetrievalModels.Context> contexts = new java.util.ArrayList<>(enriched.facts());
        contexts.addAll(retrieved.result().contexts());
        List<QueryModels.Source> sources = new java.util.ArrayList<>();
        for (int i = 0; i < contexts.size(); i++) {
            sources.add(QueryModels.Source.of(i + 1, contexts.get(i)));
        }
        QueryOutcome text = step(r, "generate", "生成回答", () -> {
            if (contexts.isEmpty()) {
                return new QueryOutcome("ANSWER", "在專案文件中找不到可回答這個問題的內容。", List.of(), null, null,
                        retrieved.choice().name(), 0, List.of(), null);
            }
            QueryAgentPorts.Generated g = ports().generate(r.runId(), retrieved.choice().analysis().question(), contexts);
            return new QueryOutcome("ANSWER", g.answer(), g.citations(), g.support(), null, retrieved.choice().name(),
                    contexts.stream().mapToInt(RetrievalModels.Context::tokens).sum(), sources, null);
        }, o -> {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("citations", o.citations().size());
            d.put("support", o.support() == null ? "未檢查" : o.support());
            d.put("contextTokens", o.contextTokens());
            return d;
        });
        if (contexts.isEmpty() || !ports().actionEnabled(r.projectId(), "report")) {
            return text;
        }
        // 圖文報告失敗不影響文字回答
        try {
            QueryAgentPorts.Report report = step(r, "report", "整理圖文報告", () -> ports().report(r.runId(),
                    r.projectId(), retrieved.choice().analysis().question(), retrieved.choice().analysis().type().name(),
                    text.answer(), contexts),
                    x -> Map.of("note", x.note(), "ok", x.spec() != null));
            return new QueryOutcome(text.kind(), text.answer(), text.citations(), text.support(), null, text.strategy(),
                    text.contextTokens(), text.sources(), report.spec());
        } catch (RuntimeException e) {
            return text;
        }
    }

    /** 檢索命中的切塊（給前端畫卡片；最多 40 筆，內文只留開頭）。 */
    static List<Map<String, Object>> hits(RetrievalModels.Result result) {
        return result.hits().stream().limit(40).map(h -> {
            RetrievalModels.Candidate c = h.candidate();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("chunkId", c.chunkId());
            m.put("documentId", c.documentId());
            m.put("sourceName", c.sourceName());
            m.put("kind", c.kind());
            m.put("pageFrom", c.pageFrom());
            m.put("pageTo", c.pageTo());
            m.put("heading", c.headingPath() == null || c.headingPath().isEmpty() ? null : c.headingPath().getLast());
            m.put("snippet", snippet(c.content(), 90));
            m.put("tracks", c.tracks());
            // 注意：三元運算混用 null 與 double 會自動拆箱成 double 而 NPE，故明確用 Double
            Double score = !Double.isNaN(h.rerankScore()) ? Double.valueOf(h.rerankScore())
                    : Double.isNaN(c.vectorScore()) ? null : Double.valueOf(c.vectorScore());
            m.put("score", score);
            return m;
        }).toList();
    }

    /** 送進回答的內容摘要（種類、文件、頁碼、標籤、token）。 */
    static List<Map<String, Object>> items(List<RetrievalModels.Context> contexts) {
        return contexts.stream().map(c -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", c.kind());
            m.put("chunkKind", c.chunkKind());
            m.put("documentId", c.documentId());
            m.put("sourceName", c.sourceName());
            m.put("pageFrom", c.pageFrom());
            m.put("pageTo", c.pageTo());
            m.put("label", c.label());
            m.put("tokens", c.tokens());
            return m;
        }).toList();
    }

    /** 內文開頭（去掉換行與 Markdown 標記）。 */
    static String snippet(String text, int max) {
        if (text == null) {
            return "";
        }
        String t = text.replaceAll("[#|*`>\\-]+", " ").replaceAll("\\s+", " ").strip();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    /** 執行一個步驟並寫紀錄。 */
    private <T> T step(QueryRequest r, String action, String label, Supplier<T> body,
            java.util.function.Function<T, Object> detail) {
        long id = ports().startStep(r.runId(), action, label);
        try {
            T out = body.get();
            ports().finishStep(id, "DONE", out == null ? Map.of() : detail.apply(out));
            return out;
        } catch (RuntimeException e) {
            ports().finishStep(id, "FAILED", Map.of("error", String.valueOf(e.getMessage())));
            throw e;
        }
    }

    private static String label(String key) {
        return switch (key) {
            case "period" -> "期間";
            case "region" -> "地區";
            default -> key;
        };
    }

    private QueryAgentPorts ports() {
        QueryAgentPorts p = fixed != null ? fixed : provider.getIfAvailable();
        if (p == null) {
            throw new IllegalStateException("查詢 agent 未啟用（需要向量模型金鑰）");
        }
        return p;
    }
}
