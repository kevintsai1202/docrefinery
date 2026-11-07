package io.docrefinery.pipeline.table.query;

import io.docrefinery.llm.audit.CorrelationIds;
import io.docrefinery.storage.schema.CategoryRow;
import io.docrefinery.storage.schema.DimensionRow;
import io.docrefinery.storage.schema.ProjectSchemaStore;
import io.docrefinery.storage.table.FactQueryStore;
import io.docrefinery.storage.table.FactQueryStore.Criteria;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 表格資料查詢服務（P4-1）：REST（api 的 DataQueryController）與 MCP 工具共用同一套邏輯，
 * 不讓 mcp 模組反向相依 api。只接受結構化條件；SQL 由 {@link FactQueryStore} 參數化組成。
 */
public class TableDataService {

    /** 每次查詢的筆數上限。 */
    public static final int MAX_LIMIT = 1000;
    /** 預設筆數。 */
    public static final int DEFAULT_LIMIT = 200;

    /**
     * 指標選擇的參數（來自設定頁，依專案取值）。
     *
     * @param candidates 送 Jev 的候選數
     * @param threshold  自動採用門檻
     * @param margin     領先第二名的差距
     */
    public record ResolveOptions(int candidates, double threshold, double margin) {
    }

    /**
     * 查詢條件（REST 與 MCP 共用）。欄位說明見 {@link FactQueryStore.Criteria}；groupBy 有值時回傳彙總。
     */
    public record Query(String category, Map<String, List<String>> dimensions, String periodFrom, String periodTo,
                        String labelContains, Boolean includeTotals, Boolean includeReview, List<UUID> documentIds,
                        List<String> groupBy, String aggregate, Integer limit, List<String> indicators) {
    }

    /** 查詢結果：facts 與 groups 擇一有值；truncated 表示達到筆數上限。 */
    public record Result(List<FactQueryStore.FactHit> facts, List<FactQueryStore.Group> groups, boolean truncated,
                         int limit) {
    }

    private final FactQueryStore query;
    private final ProjectSchemaStore schema;
    private final IndicatorResolver resolver;

    public TableDataService(FactQueryStore query, ProjectSchemaStore schema, IndicatorResolver resolver) {
        this.query = query;
        this.schema = schema;
        this.resolver = resolver;
    }

    /** 能查什麼：種類（表格數、事實數、期間、單位）、各種類常見指標、維度與實際出現的值、查詢注意事項。 */
    public Map<String, Object> catalog(UUID projectId) {
        Map<String, String> categoryNames = new LinkedHashMap<>();
        List<CategoryRow> defined = schema.categories(projectId);
        defined.forEach(c -> categoryNames.put(c.code(), c.name()));
        List<Map<String, Object>> categories = new ArrayList<>();
        for (Map<String, Object> row : query.categorySummary(projectId)) {
            Map<String, Object> m = new LinkedHashMap<>(row);
            String code = (String) row.get("category");
            m.put("name", code.isEmpty() ? "（未分類）" : categoryNames.getOrDefault(code, code));
            categories.add(m);
        }
        Map<String, Map<String, Long>> present = query.dimensionValues(projectId);
        List<Map<String, Object>> dimensions = new ArrayList<>();
        for (DimensionRow d : schema.dimensions(projectId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", d.code());
            m.put("name", d.name());
            m.put("description", d.description());
            m.put("values", present.getOrDefault(d.code(), Map.of()));
            dimensions.add(m);
        }
        Map<String, List<String>> indicators = new LinkedHashMap<>();
        for (FactQueryStore.IndicatorRow x : query.indicators(projectId, null, 500)) {
            List<String> list = indicators.computeIfAbsent(x.category() == null ? "" : x.category(),
                    k -> new ArrayList<>());
            if (list.size() < 30) {
                list.add(x.indicator());
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("categories", categories);
        out.put("definedCategories", defined.stream().map(CategoryRow::code).toList());
        out.put("indicators", indicators);
        out.put("dimensions", dimensions);
        out.put("notes", List.of("期間為西元年（2024）或年月（2024-10）",
                "數值有原值（value、unit）與標準值（stdValue、stdUnit，千人已換算為人）",
                "彙總格（總計、平均）預設排除，includeTotals=true 才包含",
                "先用指標選擇（resolve）選定指標，再以 indicators 精確查詢；labelContains 只做模糊篩選",
                "彙總一律依指標與標準單位分組，不同指標不會加在一起"));
        return out;
    }

    /** 依條件查事實或彙總。 */
    public Result query(UUID projectId, Query r) {
        int limit = Math.max(1, Math.min(MAX_LIMIT, r.limit() == null ? DEFAULT_LIMIT : r.limit()));
        Criteria c = new Criteria(projectId, r.category(), r.dimensions(), r.periodFrom(), r.periodTo(),
                r.labelContains(), Boolean.TRUE.equals(r.includeTotals()),
                r.includeReview() == null || r.includeReview(), r.documentIds(), r.indicators());
        if (r.groupBy() != null && !r.groupBy().isEmpty()) {
            List<FactQueryStore.Group> groups = query.aggregate(c, r.groupBy(), r.aggregate(), limit);
            return new Result(null, groups, groups.size() >= limit, limit);
        }
        List<FactQueryStore.FactHit> facts = query.facts(c, limit);
        return new Result(facts, null, facts.size() >= limit, limit);
    }

    /**
     * 指標選擇：先選指標再查數據。
     *
     * @throws IllegalArgumentException 問題空白
     */
    public IndicatorResolver.Resolution resolve(UUID projectId, String question, String category, ResolveOptions o) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("須提供問題");
        }
        List<IndicatorResolver.Candidate> candidates = query.indicators(projectId, category, 2000).stream()
                .map(x -> new IndicatorResolver.Candidate(x.indicator(), x.category(), x.title(), x.facts()))
                .toList();
        return resolver.resolve(question, candidates, o.candidates(), o.threshold(), o.margin(),
                CorrelationIds.document(projectId));
    }

    /** 單一數值的來源（報告、頁碼、表名、原始儲存格、bbox、檢視網址）；找不到為 null。 */
    public Map<String, Object> source(UUID projectId, long factId) {
        Map<String, Object> s = query.source(projectId, factId);
        if (s == null) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>(s);
        out.put("viewerUrl", "/viewer/index.html?doc=" + s.get("document_id"));
        return out;
    }
}
