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

    /** 專案維度定義（反問選項的名稱與同義詞）；可為 null（不問維度）。 */
    private io.docrefinery.storage.schema.ProjectSchemaStore schema;

    /** 設定專案維度定義。 */
    public StoreQueryAgentPorts withSchema(io.docrefinery.storage.schema.ProjectSchemaStore schema) {
        this.schema = schema;
        return this;
    }

    /** 反問用的維度分布：設定 query.clarify-dimensions 的每個維度，取定義（名稱、同義詞）與事實筆數。 */
    private java.util.Map<String, ConditionClarifier.Dimension> dimensions(UUID projectId, List<String> indicators) {
        java.util.Map<String, ConditionClarifier.Dimension> out = new java.util.LinkedHashMap<>();
        if (schema == null || indicators.isEmpty()) {
            return out;
        }
        List<String> codes = clarifyDimensions(projectId);
        for (io.docrefinery.storage.schema.DimensionRow d : schema.dimensions(projectId)) {
            if (!codes.contains(d.code())) {
                continue;
            }
            java.util.Map<String, Long> counts = facts.dimensionCounts(projectId, d.code(), indicators);
            List<ConditionClarifier.Value> values = new ArrayList<>();
            d.values().forEach(v -> {
                Long n = counts.get(v.value());
                if (n != null && n > 0) {
                    values.add(new ConditionClarifier.Value(v.value(), v.synonyms(), n));
                }
            });
            out.put(d.code(), new ConditionClarifier.Dimension(d.code(), d.name(), values,
                    counts.getOrDefault(null, 0L)));
        }
        return out;
    }

    private List<String> clarifyDimensions(UUID projectId) {
        String raw = settings.raw("query.clarify-dimensions", projectId);
        return raw == null || raw.isBlank() ? List.of()
                : java.util.Arrays.stream(raw.split("[,，]")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    /** 圖譜（圖譜路線用）；可為 null。 */
    private io.docrefinery.storage.graph.GraphStore graphStore;
    /** 文件摘要；可為 null。 */
    private io.docrefinery.storage.chunk.ChunkDigestStore digestStore;
    private org.springframework.jdbc.core.simple.JdbcClient jdbc;

    /** 圖文報告（有 LLM 時才有）。 */
    private ReportComposer reports;

    /** 設定圖文報告的產生器（沒有 LLM 時不設定，報告步驟回「未提供」）。 */
    public StoreQueryAgentPorts withReports(ReportComposer reports) {
        this.reports = reports;
        return this;
    }

    @Override
    public Report report(UUID runId, UUID projectId, String question, String questionType, String answer,
                         List<RetrievalModels.Context> contexts) {
        if (reports == null) {
            return new Report(null, "未設定 LLM，不產生圖文報告");
        }
        // 回答開頭的「依據不足」提醒是給文字回答看的，不帶進報告（報告會照抄成段落）
        String body = answer == null ? "" : answer.replaceFirst("^（依據不足[^\n]*\n+", "");
        return reports.compose("query:" + runId, question, questionType, body, contexts);
    }

    /** 設定圖譜路線的資料來源。 */
    public StoreQueryAgentPorts withGraph(io.docrefinery.storage.graph.GraphStore graphStore,
            io.docrefinery.storage.chunk.ChunkDigestStore digestStore, org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.graphStore = graphStore;
        this.digestStore = digestStore;
        this.jdbc = jdbc;
        return this;
    }

    /** 每個地區或年度節點最多取幾份文件、全部最多幾份。 */
    private static final int GRAPH_DOCS_PER_NODE = 2;
    private static final int GRAPH_DOCS_MAX = 8;

    @Override
    public GraphContexts graph(UUID projectId, String question) {
        if (graphStore == null) {
            return new GraphContexts(List.of(), "未設定圖譜");
        }
        List<io.docrefinery.pipeline.retrieval.GraphCoverage.NodeRef> nodes = new ArrayList<>();
        for (String kind : List.of("REGION", "PERIOD")) {
            graphStore.nodesOfKind(projectId, kind).forEach(n -> nodes.add(
                    new io.docrefinery.pipeline.retrieval.GraphCoverage.NodeRef(n.id(), n.kind(), n.key(), n.label())));
        }
        var matched = io.docrefinery.pipeline.retrieval.GraphCoverage.match(question, nodes);
        if (!io.docrefinery.pipeline.retrieval.GraphCoverage.triggered(question, matched)) {
            return new GraphContexts(List.of(), matched.isEmpty() ? "問題沒有提到圖譜中的地區或年度"
                    : "只提到 " + matched.stream().map(n -> n.label()).toList() + "，不需依節點補文件");
        }
        // 各節點相連的文件輪流挑，每個地區、年度都有代表
        List<List<UUID>> perNode = matched.stream()
                .map(n -> graphStore.documentsLinkedTo(n.id(), GRAPH_DOCS_PER_NODE)).toList();
        List<UUID> docs = io.docrefinery.pipeline.retrieval.GraphCoverage.roundRobin(perNode, GRAPH_DOCS_MAX);
        List<RetrievalModels.Context> out = new ArrayList<>();
        for (UUID doc : docs) {
            documentDigest(doc, matched.stream().map(n -> n.label()).toList()).ifPresent(out::add);
        }
        return new GraphContexts(out, "節點 " + matched.stream().map(n -> n.label()).toList() + " → "
                + out.size() + " 份文件摘要");
    }

    /** 文件的文件摘要（含來源與頁碼）。 */
    private Optional<RetrievalModels.Context> documentDigest(UUID documentId, List<String> nodes) {
        if (digestStore == null || jdbc == null) {
            return Optional.empty();
        }
        return jdbc.sql("""
                SELECT t.document_id AS parsed, d.source_name FROM document d JOIN parse_task t ON t.id = d.task_id
                WHERE d.id = ?
                """).param(documentId).query((rs, i) -> new Object[] {rs.getObject("parsed", UUID.class),
                rs.getString("source_name")}).optional().flatMap(row -> digestStore.list((UUID) row[0]).stream()
                .filter(g -> io.docrefinery.storage.chunk.ChunkDigestStore.DOCUMENT.equals(g.level())).findFirst()
                .map(g -> new RetrievalModels.Context("DOCUMENT_DIGEST", documentId, (String) row[1], g.pageFrom(),
                        g.pageTo(), "圖譜：" + String.join("、", nodes), g.content(),
                        io.docrefinery.pipeline.digest.DocumentDigester.tokens(g.content()))));
    }

    /** 問題解析出的指標與原因。 */
    private record Indicators(List<String> list, String reason) {
    }

    /**
     * 解析問題的指標：自動採用時用選定的指標；前幾名分數接近（常是同一指標的不同寫法）時，取分數過門檻的前 3 個。
     * 同一次查詢內（反問判斷與查事實）結果相同，Jev 評分有快取。
     */
    private Indicators indicators(UUID projectId, String question) {
        if (tableData == null) {
            return new Indicators(List.of(), "未設定表格查詢");
        }
        var options = io.docrefinery.api.web.DataQueryController.resolveOptions(settings, projectId);
        var resolution = tableData.resolve(projectId, question, null, options);
        List<String> list = resolution.autoSelected() && resolution.chosen() != null
                ? List.of(resolution.chosen().candidate().indicator())
                : resolution.ranked().stream().filter(x -> x.score() >= options.threshold()).limit(3)
                        .map(x -> x.candidate().indicator()).distinct().toList();
        return new Indicators(list, resolution.reason());
    }

    /** 設定的維度是否都已回答（都答了就不必解析指標）。 */
    private boolean answeredAll(UUID projectId, Set<String> answered) {
        return answered.containsAll(clarifyDimensions(projectId));
    }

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
    public Optional<Clarification> missingCondition(UUID projectId, String question, QuestionType type,
            Set<String> answered) {
        // 地區等維度：先解析問題的指標，只看這些指標的事實是否分地區
        java.util.Map<String, ConditionClarifier.Dimension> dims = (type == QuestionType.FACT
                || type == QuestionType.TREND) && !answeredAll(projectId, answered)
                ? dimensions(projectId, indicators(projectId, question).list()) : java.util.Map.of();
        return new ConditionClarifier(clarifyDimensions(projectId)).missing(question, type, answered,
                facts.years(projectId), dims);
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
    public Facts facts(UUID projectId, String question, java.util.Map<String, String> answers) {
        if (tableData == null) {
            return new Facts(Optional.empty(), "未設定表格查詢");
        }
        Indicators found = indicators(projectId, question);
        List<String> indicators = found.list();
        if (indicators.isEmpty()) {
            return new Facts(Optional.empty(), "找不到有把握的指標（" + found.reason() + "），只用檢索內容");
        }
        String indicator = String.join("、", indicators);
        // 反問的回答（地區等）轉成維度篩選：「臺中市」只查臺中市、「全國」只查沒有地區的事實
        java.util.Map<String, List<String>> filters = new ConditionClarifier(clarifyDimensions(projectId))
                .filters(question, answers, dimensions(projectId, indicators));
        var result = tableData.query(projectId, new io.docrefinery.pipeline.table.query.TableDataService.Query(null,
                filters.isEmpty() ? null : filters, null, null, null, true, null, null, null, null, 300, indicators));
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
        // 每段內容先編好全域編號〔n〕，分批時編號不變，引用才對得回來源
        List<String> blocks = new ArrayList<>();
        for (int i = 0; i < contexts.size(); i++) {
            RetrievalModels.Context c = contexts.get(i);
            blocks.add("〔" + (i + 1) + "〕" + c.sourceName() + " 第 " + c.pageFrom()
                    + (c.pageTo() > c.pageFrom() ? "～" + c.pageTo() : "") + " 頁"
                    + (c.label() == null || c.label().isBlank() ? "" : "｜" + c.label()) + "\n" + c.text() + "\n\n");
        }
        StringBuilder sb = new StringBuilder();
        int limit = settings.getInt("query.batch-token-limit", null);
        List<Integer> tokens = contexts.stream().map(RetrievalModels.Context::tokens).toList();
        if (contexts.size() > 1 && tokens.stream().mapToInt(Integer::intValue).sum() > limit) {
            // 多文件分批彙整：每批先抽出與問題相關的事實（保留編號），再以各批摘錄回答
            List<List<Integer>> batches = ContextBatches.split(tokens, limit);
            for (int b = 0; b < batches.size(); b++) {
                StringBuilder part = new StringBuilder();
                batches.get(b).forEach(i -> part.append(blocks.get(i)));
                long step = startStep(runId, "batch", "分批彙整 " + (b + 1) + "／" + batches.size());
                try {
                    String notes = gateway.text(ModelRole.SUMMARY, "query-batch", """
                            從下面編號的資料中，抽出所有與問題有關的事實與數字，條列寫出，每項後面保留來源編號（例如〔3〕）。
                            數字、單位、年份照原文，不要推論。沒有相關內容就只回答「無」。

                            問題：{question}

                            資料：
                            {context}""".replace("{question}", question).replace("{context}", part.toString()),
                            "query:" + runId);
                    sb.append("【第 ").append(b + 1).append(" 批摘錄】\n").append(notes == null ? "" : notes.strip())
                            .append("\n\n");
                    finishStep(step, "DONE", java.util.Map.of("contexts", batches.get(b).size(),
                            "tokens", batches.get(b).stream().mapToInt(tokens::get).sum()));
                } catch (RuntimeException e) {
                    finishStep(step, "FAILED", java.util.Map.of("error", String.valueOf(e.getMessage())));
                    throw e;
                }
            }
        } else {
            blocks.forEach(sb::append);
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
            // 逐句判斷：每句只拿它引用的資料（整份一次判斷的分數變異太大）
            support = AnswerSupport.judge(jev, answer,
                    n -> n >= 1 && n <= contexts.size() ? contexts.get(n - 1).text() : null, sb.toString(),
                    "query:" + runId);
        }
        String text = answer == null ? "" : answer.strip();
        // 依據偏低（Jev 判斷回答與資料對應度低）：回答前標註，提醒使用者核對來源（設定 query.min-support）
        if (support != null && support < settings.getDouble("query.min-support", null)) {
            text = "（依據不足：回答與資料的對應度 %.2f，請以下方來源核對）\n\n".formatted(support) + text;
        }
        return new Generated(text, citations, support);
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
