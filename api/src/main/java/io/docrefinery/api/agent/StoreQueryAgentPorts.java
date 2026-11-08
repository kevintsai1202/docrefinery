package io.docrefinery.api.agent;

import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import io.docrefinery.mcp.agent.QueryAgentPorts;
import io.docrefinery.mcp.agent.QueryModels.Citation;
import io.docrefinery.mcp.agent.QueryModels.Clarification;
import io.docrefinery.mcp.agent.QueryModels.QuestionType;
import io.docrefinery.pipeline.digest.JevDigestJudge;
import io.docrefinery.pipeline.retrieval.RetrievalModels;
import io.docrefinery.pipeline.retrieval.RetrievalOptions;
import io.docrefinery.pipeline.retrieval.RetrievalPipeline;
import io.docrefinery.storage.ai.AiResultCacheStore;
import io.docrefinery.storage.query.QueryRunStore;
import io.docrefinery.storage.table.FactQueryStore;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 查詢 agent 的正式依賴：Jev（問題類型、依據檢查）、檢索流程、LLMGateway（回答）、設定（策略、action 開關）、執行紀錄。
 */
public class StoreQueryAgentPorts implements QueryAgentPorts {

    /** Jev 題目版本（快取用）。 */
    static final String QUESTIONS_VERSION = "2";

    private static final JevQuestion TYPE = new JevQuestion.Choice(
            "`question` 是對一批統計報告與文件的提問。它屬於哪一類？", Map.of(
                    "FACT", "問特定數字、定義或單一事實，包含兩個年度的比較（例如某年某指標是多少、比某年增加多少）",
                    "SECTION", "要一個主題的完整說明或一張表的比較（例如各年齡層的差異、某議題的分析）",
                    "TREND", "要整體概況，或跨多份報告、三個以上年度的趨勢（例如近十年變化、各報告的整體趨勢）",
                    "FULL", "要逐段細讀整份文件、完整列出所有項目"));
    /** 問題已指明期間（年份、近年、歷年…）。 */
    private static final Pattern HAS_PERIOD = Pattern.compile(
            "(\\d{2,4}\\s*年|20\\d{2}|19\\d{2}|近\\s*\\d*\\s*年|今年|去年|最新|歷年|趨勢|變化|各年|期間|月)");

    private final RetrievalPipeline retrieval;
    private final RuntimeSettings settings;
    private final QueryRunStore runs;
    private final FactQueryStore facts;
    /** 以下可為 null（未設定金鑰）。 */
    private final LlmGateway gateway;
    private final JevClient jev;
    private final AiResultCacheStore cache;
    private final Clock clock;
    private final String jevModel;
    private final JsonMapper json = JsonMapper.builder().build();
    /** 表格資料查詢（指標解析、事實查詢）；可為 null。 */
    private io.docrefinery.pipeline.table.query.TableDataService tableData;

    /** 設定表格資料查詢。 */
    public StoreQueryAgentPorts withTableData(io.docrefinery.pipeline.table.query.TableDataService tableData) {
        this.tableData = tableData;
        return this;
    }

    public StoreQueryAgentPorts(RetrievalPipeline retrieval, RuntimeSettings settings, QueryRunStore runs,
            FactQueryStore facts, LlmGateway gateway, JevClient jev, AiResultCacheStore cache, Clock clock,
            String jevModel) {
        this.retrieval = retrieval;
        this.settings = settings;
        this.runs = runs;
        this.facts = facts;
        this.gateway = gateway;
        this.jev = jev;
        this.cache = cache;
        this.clock = clock;
        this.jevModel = jevModel;
    }

    @Override
    public QuestionType questionType(String question) {
        if (jev == null) {
            return QuestionType.FACT;
        }
        String key = AiResultCacheStore.key("jev", jevModel, "query-type", QUESTIONS_VERSION, question);
        Optional<String> hit = cache == null ? Optional.empty() : cache.get(key, clock.instant());
        if (hit.isPresent()) {
            return QuestionType.valueOf(hit.get());
        }
        JevAnswer a = jev.ask("query-type", Map.of("question", question), Map.of("type", TYPE), null).get("type");
        QuestionType t = a instanceof JevAnswer.Choice c ? QuestionType.valueOf(c.choice()) : QuestionType.FACT;
        if (cache != null) {
            cache.put(key, "jev", jevModel, "query-type", t.name(), clock.instant());
        }
        return t;
    }

    @Override
    public boolean actionEnabled(UUID projectId, String action) {
        return settings.getBool("query.actions." + action, projectId);
    }

    /**
     * 期間：問題沒指明期間、且專案資料有多個年度時反問（選項為最近 5 個年度＋「各年度（趨勢）」）。
     * 規則判斷（不呼叫外部服務）。
     */
    @Override
    public Optional<Clarification> missingCondition(UUID projectId, String question, Set<String> answered) {
        if (answered.contains("period") || HAS_PERIOD.matcher(question).find()) {
            return Optional.empty();
        }
        List<String> years = facts.years(projectId);
        if (years.size() < 2) {
            return Optional.empty();
        }
        // 選項同時寫民國與西元（報告多用民國年）；先給「最新一期」
        List<String> options = new ArrayList<>();
        options.add("最新一期");
        years.stream().limit(5).forEach(y -> options.add("民國 " + (Integer.parseInt(y) - 1911) + " 年（" + y + "）"));
        options.add("各年度（看趨勢）");
        return Optional.of(new Clarification("period", "想看哪一個期間的資料？", options, true));
    }

    /** 策略：設定 query.strategy-by-type 對應名稱 → retrieval.strategies 的欄位覆寫在預設檢索選項上。 */
    @Override
    public Strategy strategy(UUID projectId, QuestionType type, String override) {
        JsonNode byType = json.readTree(settings.raw("query.strategy-by-type", projectId));
        String name = override != null && !override.isBlank() ? override : byType.path(type.name()).asString("precise");
        JsonNode s = json.readTree(settings.raw("retrieval.strategies", projectId)).path(name);
        if (s.isMissingNode()) {
            throw new IllegalArgumentException("找不到檢索策略：" + name);
        }
        RetrievalOptions d = settings.retrievalOptions(projectId);
        RetrievalOptions o = new RetrievalOptions(d.keywords(), d.useDigests(), d.vectorMinScore(),
                s.path("maxCandidates").asInt(d.maxCandidates()),
                s.has("filter") ? RetrievalOptions.Filter.valueOf(s.path("filter").asString()) : d.filter(),
                s.path("jevThreshold").asDouble(d.jevThreshold()), s.path("rerankThreshold").asDouble(d.rerankThreshold()),
                s.path("rerankKeep").asInt(d.rerankKeep()),
                s.has("expansion") ? RetrievalOptions.Expansion.valueOf(s.path("expansion").asString()) : d.expansion(),
                s.path("tokenBudget").asInt(d.tokenBudget()), s.path("perDocument").asInt(d.perDocument()),
                s.path("multiDocThreshold").asInt(d.multiDocThreshold()));
        String reason = override != null && !override.isBlank() ? "指定策略"
                : "問題類型 " + type + " → " + s.path("label").asString(name);
        return new Strategy(name, o, reason);
    }

    @Override
    public RetrievalModels.Result retrieve(UUID projectId, String question, RetrievalOptions options) {
        return retrieval.retrieve(projectId, question, options);
    }

    @Override
    public Facts facts(UUID projectId, String question) {
        if (tableData == null) {
            return new Facts(Optional.empty(), "未設定表格查詢");
        }
        var options = io.docrefinery.api.web.DataQueryController.resolveOptions(settings, projectId);
        var resolution = tableData.resolve(projectId, question, null, options);
        // 自動採用時用選定的指標；前幾名分數接近（常是同一指標的不同寫法）時，取分數過門檻的前 3 個一起查
        List<String> indicators = resolution.autoSelected() && resolution.chosen() != null
                ? List.of(resolution.chosen().candidate().indicator())
                : resolution.ranked().stream().filter(x -> x.score() >= options.threshold()).limit(3)
                        .map(x -> x.candidate().indicator()).distinct().toList();
        if (indicators.isEmpty()) {
            return new Facts(Optional.empty(), "找不到有把握的指標（" + resolution.reason() + "），只用檢索內容");
        }
        String indicator = String.join("、", indicators);
        var result = tableData.query(projectId, new io.docrefinery.pipeline.table.query.TableDataService.Query(null,
                null, null, null, null, true, null, null, null, null, 300, indicators));
        if (result.facts() == null || result.facts().isEmpty()) {
            return new Facts(Optional.empty(), "指標「" + indicator + "」沒有數值");
        }
        StringBuilder sb = new StringBuilder("指標：" + indicator + "（表格事實，依期間排序；來源為報告與頁碼）\n");
        result.facts().stream().sorted(java.util.Comparator.comparing(
                (io.docrefinery.storage.table.FactQueryStore.FactHit f) -> f.period() == null ? "" : f.period()))
                .forEach(f -> sb.append(f.period() == null ? "（無期間）" : f.period()).append("｜")
                        .append(indicators.size() > 1 ? f.indicator() + "｜" : "")
                        .append(f.dimensions() == null || f.dimensions().isEmpty() ? "總計" : f.dimensions().toString())
                        .append("｜").append(f.value() == null ? f.raw() : f.value().toPlainString())
                        .append(f.unit() == null ? "" : " " + f.unit()).append("｜").append(f.sourceName())
                        .append(" 第 ").append(f.pageNo()).append(" 頁 ").append(f.title() == null ? "" : f.title())
                        .append("\n"));
        int page = result.facts().stream().mapToInt(io.docrefinery.storage.table.FactQueryStore.FactHit::pageNo)
                .min().orElse(1);
        long docs = result.facts().stream().map(io.docrefinery.storage.table.FactQueryStore.FactHit::sourceName)
                .distinct().count();
        String text = sb.toString();
        return new Facts(Optional.of(new RetrievalModels.Context("FACTS", null,
                "表格事實（" + result.facts().size() + " 筆，" + docs + " 份文件）", page, page, indicator, text,
                io.docrefinery.pipeline.digest.DocumentDigester.tokens(text))),
                "指標「" + indicator + "」" + result.facts().size() + " 筆、" + docs + " 份文件"
                        + (result.truncated() ? "（已達上限 300）" : ""));
    }

    @Override
    public Generated generate(UUID runId, String question, List<RetrievalModels.Context> contexts) {
        if (gateway == null) {
            throw new IllegalStateException("未設定 LLM 金鑰，無法生成回答");
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < contexts.size(); i++) {
            RetrievalModels.Context c = contexts.get(i);
            sb.append("〔").append(i + 1).append("〕").append(c.sourceName()).append(" 第 ").append(c.pageFrom())
                    .append(c.pageTo() > c.pageFrom() ? "～" + c.pageTo() : "").append(" 頁")
                    .append(c.label() == null || c.label().isBlank() ? "" : "｜" + c.label()).append('\n')
                    .append(c.text()).append("\n\n");
        }
        String prompt = """
                你是政府統計與文件查詢助理。只根據下面編號的資料回答問題，以繁體中文作答：
                - 每個數字或事實後面標出來源編號，例如「女性勞參率 51.95%〔2〕」。
                - 資料沒有提到的內容不要回答，明確說「資料中沒有」。不要推測或使用外部知識。
                - 數字、單位、年份照原文；民國與西元並存時照原文寫法。
                - 先直接回答，再補充必要的比較或說明。

                問題：{question}

                資料：
                {context}""".replace("{question}", question).replace("{context}", sb.toString());
        String answer = gateway.text(ModelRole.SYNTHESIS, "query-answer", prompt,
                "query:" + runId);
        // 引用：回答裡出現的編號
        Set<Integer> used = new LinkedHashSet<>();
        Matcher m = Pattern.compile("〔(\\d+)〕").matcher(answer == null ? "" : answer);
        while (m.find()) {
            int n = Integer.parseInt(m.group(1));
            if (n >= 1 && n <= contexts.size()) {
                used.add(n);
            }
        }
        List<Citation> citations = new ArrayList<>();
        for (int n : used) {
            RetrievalModels.Context c = contexts.get(n - 1);
            citations.add(new Citation(n, c.kind(), c.sourceName(), c.pageFrom(), c.pageTo(), c.label()));
        }
        Double support = null;
        if (jev != null && answer != null && !answer.isBlank()) {
            String source = sb.length() > 30_000 ? sb.substring(0, 30_000) : sb.toString();
            support = new JevDigestJudge(jev, null).judge(answer, source).support();
        }
        return new Generated(answer == null ? "" : answer.strip(), citations, support);
    }

    @Override
    public long startStep(UUID runId, String action, String label) {
        return runs.startStep(runId, action, label, clock.instant());
    }

    @Override
    public void finishStep(long stepId, String status, Object detail) {
        runs.finishStep(stepId, status, detail, clock.instant());
    }

    @Override
    public void plan(UUID runId, String questionType, String strategy) {
        runs.setPlan(runId, questionType, strategy);
    }
}
