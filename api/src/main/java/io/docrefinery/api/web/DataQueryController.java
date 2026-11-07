package io.docrefinery.api.web;

import io.docrefinery.api.project.ProjectSchemaService;
import io.docrefinery.storage.schema.CategoryRow;
import io.docrefinery.storage.schema.DimensionRow;
import io.docrefinery.storage.table.FactQueryStore;
import io.docrefinery.storage.table.FactQueryStore.Criteria;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 表格資料查詢 API（讓 AI 與程式自行取得數據；之後 M4 的 MCP 工具共用同一組端點與服務）：
 * <ul>
 *   <li>{@code GET .../data/catalog}：能查什麼——表格種類（表格數、事實數、期間範圍、單位）、維度與實際出現的值；</li>
 *   <li>{@code POST .../data/query}：依種類、維度值、期間、標籤文字篩選；給 groupBy 時回傳彙總，否則回傳事實與來源；</li>
 *   <li>{@code GET .../data/facts/{factId}/source}：單一數值的來源（報告、頁碼、表名、原始儲存格、bbox）。</li>
 * </ul>
 * 只接受結構化條件，不接受 SQL；筆數上限 1,000。
 */
@RestController
@RequestMapping("/api/v1/projects/{id}/data")
public class DataQueryController {

    /** 每次查詢的筆數上限。 */
    static final int MAX_LIMIT = 1000;
    private static final int DEFAULT_LIMIT = 200;

    private final FactQueryStore query;
    private final ProjectSchemaService schema;
    /** 指標選擇（Jev 沒設金鑰時只用字面相近度）。 */
    private final io.docrefinery.pipeline.table.query.IndicatorResolver resolver;
    private final io.docrefinery.api.settings.RuntimeSettings settings;

    public DataQueryController(FactQueryStore query, ProjectSchemaService schema,
                               org.springframework.beans.factory.ObjectProvider<io.docrefinery.llm.jev.JevClient> jev,
                               io.docrefinery.api.settings.RuntimeSettings settings) {
        this.query = query;
        this.schema = schema;
        this.resolver = new io.docrefinery.pipeline.table.query.IndicatorResolver(jev.getIfAvailable());
        this.settings = settings;
    }

    /**
     * 查詢輸入。
     *
     * @param category      表格種類代碼
     * @param dimensions    維度代碼 → 允許的值（同維度 OR、不同維度 AND；空清單表示「要有此維度」）
     * @param periodFrom    期間起（「2020」「2020-05」）
     * @param periodTo      期間迄
     * @param labelContains 列或欄標籤包含的文字（找指標，例如「失業率」）
     * @param includeTotals 是否含彙總格（總計、平均），預設否
     * @param includeReview 是否含待審表格的資料，預設是（結果會標示）
     * @param documentIds   限定文件
     * @param groupBy       分組（「period」「category」或維度代碼）；有值時回傳彙總
     * @param aggregate     SUM（預設）或 AVG
     * @param limit         筆數上限（預設 200，最多 1,000）
     * @param indicators    指標精確值（建議先呼叫 indicators/resolve 選定）
     */
    public record QueryRequest(String category, Map<String, List<String>> dimensions, String periodFrom,
                               String periodTo, String labelContains, Boolean includeTotals, Boolean includeReview,
                               List<UUID> documentIds, List<String> groupBy, String aggregate, Integer limit,
                               List<String> indicators) {
    }

    /**
     * 指標解析輸入。
     *
     * @param question 使用者的問題
     * @param category 限定表格種類（可為 null）
     */
    public record ResolveRequest(String question, String category) {
    }

    /** 查詢結果：facts 與 groups 擇一有值；truncated 表示達到筆數上限。 */
    public record QueryResult(List<FactQueryStore.FactHit> facts, List<FactQueryStore.Group> groups,
                              boolean truncated, int limit) {
    }

    /** 能查什麼：種類、維度與實際出現的值、期間範圍。 */
    @GetMapping("/catalog")
    public Map<String, Object> catalog(@PathVariable UUID id) {
        ProjectSchemaService.SchemaView s = schema.get(id).orElseThrow(() -> notFound(id));
        Map<String, String> categoryNames = new LinkedHashMap<>();
        s.categories().forEach(c -> categoryNames.put(c.code(), c.name()));
        List<Map<String, Object>> categories = new ArrayList<>();
        for (Map<String, Object> row : query.categorySummary(id)) {
            Map<String, Object> m = new LinkedHashMap<>(row);
            String code = (String) row.get("category");
            m.put("name", code.isEmpty() ? "（未分類）" : categoryNames.getOrDefault(code, code));
            categories.add(m);
        }
        Map<String, Map<String, Long>> present = query.dimensionValues(id);
        List<Map<String, Object>> dimensions = new ArrayList<>();
        for (DimensionRow d : s.dimensions()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", d.code());
            m.put("name", d.name());
            m.put("description", d.description());
            m.put("values", present.getOrDefault(d.code(), Map.of()));
            dimensions.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("categories", categories);
        out.put("definedCategories", s.categories().stream().map(CategoryRow::code).toList());
        // 各種類常見指標（前 30），完整清單與選擇請用 indicators/resolve
        Map<String, List<String>> indicators = new LinkedHashMap<>();
        for (FactQueryStore.IndicatorRow x : query.indicators(id, null, 500)) {
            List<String> list = indicators.computeIfAbsent(x.category() == null ? "" : x.category(), k -> new ArrayList<>());
            if (list.size() < 30) {
                list.add(x.indicator());
            }
        }
        out.put("indicators", indicators);
        out.put("dimensions", dimensions);
        out.put("notes", List.of("期間為西元年（2024）或年月（2024-10）", "數值有原值（value、unit）與標準值（stdValue、stdUnit，千人已換算為人）",
                "彙總格（總計、平均）預設排除，includeTotals=true 才包含", "先用 indicators/resolve 選定指標，再以 indicators 精確查詢；labelContains 只做模糊篩選"));
        return out;
    }

    /** 依條件查事實或彙總。 */
    @PostMapping("/query")
    public QueryResult query(@PathVariable UUID id, @RequestBody QueryRequest r) {
        schema.get(id).orElseThrow(() -> notFound(id));
        int limit = Math.max(1, Math.min(MAX_LIMIT, r.limit() == null ? DEFAULT_LIMIT : r.limit()));
        Criteria c = new Criteria(id, r.category(), r.dimensions(), r.periodFrom(), r.periodTo(), r.labelContains(),
                Boolean.TRUE.equals(r.includeTotals()), r.includeReview() == null || r.includeReview(),
                r.documentIds(), r.indicators());
        if (r.groupBy() != null && !r.groupBy().isEmpty()) {
            List<FactQueryStore.Group> groups = query.aggregate(c, r.groupBy(), r.aggregate(), limit);
            return new QueryResult(null, groups, groups.size() >= limit, limit);
        }
        List<FactQueryStore.FactHit> facts = query.facts(c, limit);
        return new QueryResult(facts, null, facts.size() >= limit, limit);
    }

    /**
     * 指標解析：先選指標再查數據。回傳依分數排序的候選；最高分明顯領先才自動採用（chosen），
     * 否則 chosen 為 null，由使用者或呼叫端的 AI 從候選中選。
     */
    @PostMapping("/indicators/resolve")
    public io.docrefinery.pipeline.table.query.IndicatorResolver.Resolution resolve(@PathVariable UUID id,
            @RequestBody ResolveRequest r) {
        schema.get(id).orElseThrow(() -> notFound(id));
        if (r.question() == null || r.question().isBlank()) {
            throw new IllegalArgumentException("須提供問題");
        }
        List<io.docrefinery.pipeline.table.query.IndicatorResolver.Candidate> candidates = query
                .indicators(id, r.category(), 2000).stream()
                .map(x -> new io.docrefinery.pipeline.table.query.IndicatorResolver.Candidate(x.indicator(),
                        x.category(), x.title(), x.facts()))
                .toList();
        return resolver.resolve(r.question(), candidates, settings.getInt("query.indicator-candidates", id),
                settings.getDouble("query.indicator-auto-threshold", id), settings.getDouble("query.indicator-margin", id),
                io.docrefinery.llm.audit.CorrelationIds.document(id));
    }

    /** 單一數值的來源。 */
    @GetMapping("/facts/{factId}/source")
    public Map<String, Object> source(@PathVariable UUID id, @PathVariable long factId) {
        Map<String, Object> s = query.source(id, factId);
        if (s == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到資料：" + factId);
        }
        Map<String, Object> out = new LinkedHashMap<>(s);
        out.put("viewerUrl", "/viewer/index.html?doc=" + s.get("document_id"));
        return out;
    }

    /** 條件不合法（維度代碼、彙總方式）：400。 */
    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ProblemDetail> invalid(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage()));
    }

    private static ResponseStatusException notFound(UUID id) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到專案：" + id);
    }
}
