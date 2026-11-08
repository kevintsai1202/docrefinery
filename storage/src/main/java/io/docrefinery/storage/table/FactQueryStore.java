package io.docrefinery.storage.table;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 表格資料查詢（給 REST 與之後的 MCP 工具）：只接受結構化條件，SQL 由這裡組成並全部參數化，
 * 不讓呼叫端（包含 AI）直接下 SQL。維度代碼與分組欄位以白名單樣式檢查後才放進 SQL。
 */
@Component
public class FactQueryStore {

    /** 維度代碼（同專案定義的代碼規則）。 */
    private static final Pattern CODE = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {
    };

    private final NamedParameterJdbcTemplate named;
    private final JsonMapper json = JsonMapper.builder().build();

    public FactQueryStore(NamedParameterJdbcTemplate named) {
        this.named = named;
    }

    /**
     * 查詢條件。
     *
     * @param projectId     專案（必填，資料依專案隔離）
     * @param category      表格種類代碼（可為 null）
     * @param dimensions    維度代碼 → 允許的標準值（同一維度多值為 OR，不同維度為 AND）
     * @param periodFrom    期間起（含，字串比較：「2020」「2020-05」）
     * @param periodTo      期間迄（含）；只給年份時含該年所有月份
     * @param labelContains 指標或列／欄標籤包含的文字（例如「失業率」「平均薪資」）
     * @param includeTotals 是否包含彙總格（總計、平均）
     * @param includeReview 是否包含待審表格的資料
     * @param documentIds   限定文件（可為空）
     * @param indicators    指標精確值（先用指標解析選定；可為空）
     */
    public record Criteria(UUID projectId, String category, Map<String, List<String>> dimensions, String periodFrom,
                           String periodTo, String labelContains, boolean includeTotals, boolean includeReview,
                           List<UUID> documentIds, List<String> indicators) {

        public Criteria {
            dimensions = dimensions == null ? Map.of() : Map.copyOf(dimensions);
            documentIds = documentIds == null ? List.of() : List.copyOf(documentIds);
            indicators = indicators == null ? List.of() : List.copyOf(indicators);
        }
    }

    /**
     * 一個指標（指標清單與指標解析的候選）。
     *
     * @param indicator 指標名稱
     * @param category  表格種類代碼（可為 null）
     * @param title     代表性表名
     * @param facts     事實數
     */
    public record IndicatorRow(String indicator, String category, String title, long facts) {
    }

    /** 專案的指標清單（可限定種類），依事實數多到少。 */
    public List<IndicatorRow> indicators(UUID projectId, String category, int limit) {
        MapSqlParameterSource p = new MapSqlParameterSource("p", projectId).addValue("limit", limit);
        String filter = "";
        if (category != null && !category.isBlank()) {
            filter = " AND category_code = :category";
            p.addValue("category", category);
        }
        return named.query("""
                SELECT indicator, category_code, min(title) AS title, count(*) AS n
                FROM v_table_fact
                WHERE project_id = :p AND valid AND NOT is_total AND indicator IS NOT NULL%s
                GROUP BY indicator, category_code
                ORDER BY n DESC, indicator
                LIMIT :limit
                """.formatted(filter), p, (rs, n) -> new IndicatorRow(rs.getString("indicator"),
                rs.getString("category_code"), rs.getString("title"), rs.getLong("n")));
    }

    /** 一格事實與其來源。 */
    public record FactHit(long factId, UUID documentId, String sourceName, int pageNo, UUID tableId, String title,
                          String category, List<String> rowLabels, List<String> colLabels, Map<String, String> dimensions,
                          String indicator, String period, BigDecimal value, String unit, BigDecimal stdValue, String stdUnit, String raw,
                          boolean total, boolean needsReview) {
    }

    /** 彙總一組（一律依指標與標準單位分開，不同指標不會加在一起）。 */
    public record Group(Map<String, String> keys, String indicator, String stdUnit, BigDecimal value, long count,
                        List<UUID> tableIds) {
    }

    /** 查事實，依文件、頁、表、列、欄排序。 */
    public List<FactHit> facts(Criteria c, int limit) {
        MapSqlParameterSource p = new MapSqlParameterSource();
        String where = where(c, p);
        p.addValue("limit", limit);
        return named.query("""
                SELECT fact_id, document_id, source_name, page_no, table_id, title, category_code, row_labels,
                    col_labels, dimensions, indicator, period, value, unit, std_value, std_unit, raw, is_total, needs_review
                FROM v_table_fact
                WHERE %s
                ORDER BY source_name, page_no, table_id, row_no, col_no
                LIMIT :limit
                """.formatted(where), p, (rs, n) -> new FactHit(rs.getLong("fact_id"),
                rs.getObject("document_id", UUID.class), rs.getString("source_name"), rs.getInt("page_no"),
                rs.getObject("table_id", UUID.class), rs.getString("title"), rs.getString("category_code"),
                json.readValue(rs.getString("row_labels"), STRING_LIST),
                json.readValue(rs.getString("col_labels"), STRING_LIST),
                json.readValue(rs.getString("dimensions"), STRING_MAP), rs.getString("indicator"),
                rs.getString("period"),
                rs.getBigDecimal("value"), rs.getString("unit"), rs.getBigDecimal("std_value"),
                rs.getString("std_unit"), rs.getString("raw"), rs.getBoolean("is_total"),
                rs.getBoolean("needs_review")));
    }

    /**
     * 彙總：依分組欄位（period、category、或維度代碼）與標準單位分組，計算合計或平均。
     * 一律同時依標準單位分組，避免把人數與百分比加在一起。
     *
     * @param groupBy   分組：「period」「category」或維度代碼
     * @param aggregate SUM 或 AVG
     */
    public List<Group> aggregate(Criteria c, List<String> groupBy, String aggregate, int limit) {
        String fn = switch (aggregate == null ? "SUM" : aggregate.toUpperCase()) {
            case "SUM" -> "sum";
            case "AVG" -> "avg";
            default -> throw new IllegalArgumentException("彙總方式只支援 SUM 或 AVG：" + aggregate);
        };
        MapSqlParameterSource p = new MapSqlParameterSource();
        String where = where(c, p);
        List<String> cols = new ArrayList<>();
        for (String g : groupBy) {
            cols.add(switch (g) {
                case "period" -> "period";
                case "category" -> "category_code";
                default -> {
                    check(g);
                    yield "dimensions ->> '" + g + "'";
                }
            });
        }
        String select = String.join(", ", cols.stream().map(x -> x + " AS g" + cols.indexOf(x)).toList());
        String group = (cols.isEmpty() ? "" : String.join(", ", cols) + ", ") + "indicator, std_unit";
        p.addValue("limit", limit);
        return named.query("""
                SELECT %s indicator, std_unit, %s(std_value) AS v, count(*) AS n, array_agg(DISTINCT table_id) AS tables
                FROM v_table_fact
                WHERE %s AND std_value IS NOT NULL
                GROUP BY %s
                ORDER BY %s
                LIMIT :limit
                """.formatted(select.isEmpty() ? "" : select + ",", fn, where, group, group), p, (rs, n) -> {
            Map<String, String> keys = new LinkedHashMap<>();
            for (int i = 0; i < groupBy.size(); i++) {
                keys.put(groupBy.get(i), rs.getString("g" + i));
            }
            List<UUID> tables = new ArrayList<>();
            for (Object o : (Object[]) rs.getArray("tables").getArray()) {
                tables.add((UUID) o);
            }
            return new Group(keys, rs.getString("indicator"), rs.getString("std_unit"), rs.getBigDecimal("v"),
                    rs.getLong("n"), tables);
        });
    }

    /** 專案中實際出現的維度值與次數（給「能查什麼」）。 */
    public Map<String, Map<String, Long>> dimensionValues(UUID projectId) {
        Map<String, Map<String, Long>> out = new LinkedHashMap<>();
        named.query("""
                SELECT e.key, e.value, count(*) AS n
                FROM v_table_fact f, jsonb_each_text(f.dimensions) e
                WHERE f.project_id = :p AND f.valid AND e.key NOT LIKE '%\\_published'
                GROUP BY e.key, e.value ORDER BY e.key, n DESC
                """, new MapSqlParameterSource("p", projectId), rs -> {
            out.computeIfAbsent(rs.getString("key"), k -> new LinkedHashMap<>()).put(rs.getString("value"),
                    rs.getLong("n"));
        });
        return out;
    }

    /** 專案各表格種類的表格數、事實數與期間範圍。 */
    /** 專案資料的年度（期間的前 4 碼，新到舊）；查詢 agent 反問期間時當選項。 */
    /** 維度篩選值「沒有此維度」（例如全國資料沒有地區）。 */
    public static final String NO_VALUE = "(無)";

    /**
     * 專案中某些指標的事實在某維度的分布：各值的筆數（key 為 null 表示沒有此維度）。查詢 agent 判斷要不要反問用。
     */
    public Map<String, Long> dimensionCounts(UUID projectId, String code, List<String> indicators) {
        check(code);
        Map<String, Long> out = new java.util.LinkedHashMap<>();
        // 只看問題所問指標的事實：指標本身沒有分地區（只有全國）就不必問地區
        named.query("""
                SELECT f.dimensions ->> :code AS v, count(*) AS n FROM table_fact f JOIN document d ON d.id = f.document_id
                WHERE d.project_id = :p AND f.valid AND f.indicator IN (:ind) GROUP BY 1 ORDER BY 2 DESC
                """, new MapSqlParameterSource("p", projectId).addValue("code", code).addValue("ind", indicators),
                (rs, n) -> out.put(rs.getString("v"), rs.getLong("n")));
        return out;
    }

    public List<String> years(UUID projectId) {
        return named.queryForList("""
                SELECT DISTINCT left(f.period, 4) AS y FROM table_fact f JOIN document d ON d.id = f.document_id
                WHERE d.project_id = :p AND f.period ~ '^[0-9]{4}' ORDER BY y DESC
                """, new MapSqlParameterSource("p", projectId), String.class);
    }

    public List<Map<String, Object>> categorySummary(UUID projectId) {
        return named.queryForList("""
                SELECT coalesce(category_code, '') AS category, count(DISTINCT table_id) AS tables, count(*) AS facts,
                    min(period) AS period_from, max(period) AS period_to,
                    array_to_string(array_agg(DISTINCT std_unit) FILTER (WHERE std_unit IS NOT NULL), ',') AS units
                FROM v_table_fact WHERE project_id = :p AND valid
                GROUP BY 1 ORDER BY 1
                """, new MapSqlParameterSource("p", projectId));
    }

    /** 單一事實的來源（給「取得來源」：報告、頁碼、表名、bbox、原始儲存格）。 */
    public Map<String, Object> source(UUID projectId, long factId) {
        List<Map<String, Object>> rows = named.queryForList("""
                SELECT f.fact_id, f.document_id, f.source_name, f.source_sha256, f.page_no, f.block_id, f.table_id,
                    f.title, f.row_label, f.col_label, f.raw, f.value, f.unit, f.period, f.valid, f.issue,
                    t.bbox::text AS bbox
                FROM v_table_fact f JOIN doc_table t ON t.id = f.table_id
                WHERE f.project_id = :p AND f.fact_id = :id
                """, new MapSqlParameterSource("p", projectId).addValue("id", factId));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    /** 組 WHERE：只用參數；維度代碼先檢查樣式。 */
    private static String where(Criteria c, MapSqlParameterSource p) {
        List<String> w = new ArrayList<>();
        w.add("project_id = :project");
        p.addValue("project", c.projectId());
        w.add("valid");
        if (!c.includeTotals()) {
            w.add("NOT is_total");
        }
        if (!c.includeReview()) {
            w.add("NOT needs_review");
        }
        if (c.category() != null && !c.category().isBlank()) {
            w.add("category_code = :category");
            p.addValue("category", c.category());
        }
        int i = 0;
        for (Map.Entry<String, List<String>> e : c.dimensions().entrySet()) {
            check(e.getKey());
            if (e.getValue() != null && e.getValue().equals(List.of(NO_VALUE))) {
                // 沒有此維度的事實（例如全國資料沒有地區）
                w.add("dimensions -> :dk" + i + " IS NULL");
                p.addValue("dk" + i, e.getKey());
            } else if (e.getValue() == null || e.getValue().isEmpty()) {
                // 只要求有此維度
                // 不用 jsonb 的「?」運算子：會被 JDBC 當成參數佔位
                w.add("dimensions -> :dk" + i + " IS NOT NULL");
                p.addValue("dk" + i, e.getKey());
            } else {
                w.add("dimensions ->> :dk" + i + " IN (:dv" + i + ")");
                p.addValue("dk" + i, e.getKey());
                p.addValue("dv" + i, e.getValue());
            }
            i++;
        }
        if (c.periodFrom() != null && !c.periodFrom().isBlank()) {
            w.add("period >= :pf");
            p.addValue("pf", c.periodFrom());
        }
        if (c.periodTo() != null && !c.periodTo().isBlank()) {
            // 「2024」要含「2024-10」：上界補上最大月份字串
            w.add("period <= :pt");
            p.addValue("pt", c.periodTo().length() == 4 ? c.periodTo() + "-99" : c.periodTo());
        }
        if (c.labelContains() != null && !c.labelContains().isBlank()) {
            w.add("(replace(coalesce(indicator, ''), ' ', '') LIKE :label OR replace(row_label, ' ', '') LIKE :label"
                    + " OR replace(col_label, ' ', '') LIKE :label OR replace(coalesce(title, ''), ' ', '') LIKE :label)");
            p.addValue("label", "%" + c.labelContains().replace(" ", "").replace("%", "\\%") + "%");
        }
        if (!c.indicators().isEmpty()) {
            w.add("indicator IN (:indicators)");
            p.addValue("indicators", c.indicators());
        }
        if (!c.documentIds().isEmpty()) {
            w.add("document_id IN (:docs)");
            p.addValue("docs", c.documentIds());
        }
        return String.join(" AND ", w);
    }

    private static void check(String code) {
        if (code == null || !CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("維度代碼不合法：" + code);
        }
    }
}
