package io.docrefinery.mcp.agent;

import com.embabel.agent.api.annotation.AchievesGoal;
import com.embabel.agent.api.annotation.Action;
import com.embabel.agent.api.annotation.Agent;
import io.docrefinery.mcp.agent.QueryModels.Clarification;
import io.docrefinery.mcp.agent.QueryModels.QueryOutcome;
import io.docrefinery.mcp.agent.QueryModels.QueryRequest;
import io.docrefinery.mcp.agent.QueryModels.QuestionAnalysis;
import io.docrefinery.mcp.agent.QueryModels.QuestionType;
import io.docrefinery.mcp.agent.QueryModels.Retrieved;
import io.docrefinery.mcp.agent.QueryModels.StrategyChoice;
import io.docrefinery.pipeline.retrieval.RetrievalModels;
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

    private final QueryAgentPorts ports;

    public QueryAgent(QueryAgentPorts ports) {
        this.ports = ports;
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
            QuestionType type = ports.actionEnabled(request.projectId(), "analyze")
                    ? ports.questionType(question) : QuestionType.FACT;
            ports.plan(request.runId(), type.name(), null);
            // 缺條件只判斷一次，放在分析結果上（反問與選策略兩個分支共用）
            Clarification missing = ports.actionEnabled(request.projectId(), "clarify")
                    ? ports.missingCondition(request.projectId(), question,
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
            QueryAgentPorts.Strategy s = ports.strategy(r.projectId(), analysis.type(), r.strategy());
            ports.plan(r.runId(), null, s.name());
            return new StrategyChoice(analysis, s.name(), s.options(), s.reason());
        }, c -> Map.of("strategy", c.name(), "reason", c.reason(), "filter", c.options().filter().name(),
                "expansion", c.options().expansion().name()));
    }

    /** 檢索。 */
    @Action(description = "檢索相關內容")
    public Retrieved retrieve(StrategyChoice choice) {
        QueryRequest r = choice.analysis().request();
        return step(r, "retrieve", "檢索（" + choice.name() + "）", () -> new Retrieved(choice,
                ports.retrieve(r.projectId(), choice.analysis().question(), choice.options())), x -> {
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("keywords", x.result().keywords());
                    d.put("expansion", x.result().expansion().name());
                    d.put("contexts", x.result().contexts().size());
                    d.put("tokens", x.result().totalTokens());
                    d.put("trace", x.result().trace());
                    return d;
                });
    }

    /** 依檢索內容回答（目標之一）。 */
    @AchievesGoal(description = "依文件內容回答並附引用")
    @Action(description = "生成回答")
    public QueryOutcome answer(Retrieved retrieved) {
        QueryRequest r = retrieved.choice().analysis().request();
        List<RetrievalModels.Context> contexts = retrieved.result().contexts();
        return step(r, "generate", "生成回答", () -> {
            if (contexts.isEmpty()) {
                return new QueryOutcome("ANSWER", "在專案文件中找不到可回答這個問題的內容。", List.of(), null, null,
                        retrieved.choice().name(), 0);
            }
            QueryAgentPorts.Generated g = ports.generate(r.runId(), retrieved.choice().analysis().question(), contexts);
            return new QueryOutcome("ANSWER", g.answer(), g.citations(), g.support(), null, retrieved.choice().name(),
                    retrieved.result().totalTokens());
        }, o -> {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("citations", o.citations().size());
            d.put("support", o.support() == null ? "未檢查" : o.support());
            d.put("contextTokens", o.contextTokens());
            return d;
        });
    }

    /** 執行一個步驟並寫紀錄。 */
    private <T> T step(QueryRequest r, String action, String label, Supplier<T> body,
            java.util.function.Function<T, Object> detail) {
        long id = ports.startStep(r.runId(), action, label);
        try {
            T out = body.get();
            ports.finishStep(id, "DONE", out == null ? Map.of() : detail.apply(out));
            return out;
        } catch (RuntimeException e) {
            ports.finishStep(id, "FAILED", Map.of("error", String.valueOf(e.getMessage())));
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
}
