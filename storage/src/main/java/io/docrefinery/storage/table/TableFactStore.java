package io.docrefinery.storage.table;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 表格入庫的存取（doc_table、table_fact 與 document 的表格狀態）。
 */
@Component
public class TableFactStore {

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {
    };
    /** 領域代號只允許小寫英數與連字號（用於檢視名稱）。 */
    private static final Pattern DOMAIN_ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,40}");

    private final JdbcClient jdbc;
    private final NamedParameterJdbcTemplate named;
    private final JsonMapper json = JsonMapper.builder().build();

    public TableFactStore(JdbcClient jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    /**
     * 領取一份待入庫文件：解析完成，且尚未入庫（PENDING、租約過期）或入庫後又重新解析。
     */
    @Transactional
    public Optional<TableClaim> claimPending(Instant now, Duration lease) {
        Optional<UUID> id = jdbc.sql("""
                UPDATE document SET table_status = 'EXTRACTING', table_started_at = :now, table_error = NULL
                WHERE id = (
                    SELECT d.id FROM document d
                    JOIN parse_task t ON t.id = d.task_id
                    WHERE t.status = 'PARSED' AND t.document_id IS NOT NULL
                      AND (d.table_status = 'PENDING'
                           OR (d.table_status = 'EXTRACTING' AND d.table_started_at < :expired)
                           OR (d.table_status IN ('EXTRACTED', 'SKIPPED') AND d.table_parsed_id <> t.document_id))
                    ORDER BY d.created_at
                    LIMIT 1
                    FOR UPDATE OF d SKIP LOCKED)
                RETURNING id
                """)
                .param("now", Timestamp.from(now))
                .param("expired", Timestamp.from(now.minus(lease)))
                .query(UUID.class).optional();
        return id.map(docId -> jdbc.sql("""
                SELECT d.id, d.project_id, p.domain, t.document_id AS parsed_id
                FROM document d JOIN parse_task t ON t.id = d.task_id JOIN project p ON p.id = d.project_id
                WHERE d.id = ?
                """).param(docId).query((rs, n) -> new TableClaim(rs.getObject("id", UUID.class),
                rs.getObject("project_id", UUID.class), rs.getString("domain"),
                rs.getObject("parsed_id", UUID.class))).single());
    }

    /**
     * 整批取代文件的表格與事實，標記 EXTRACTED。先鎖文件列確認仍是 EXTRACTING，否則捨棄。
     *
     * @return 是否寫入
     */
    @Transactional
    public boolean replace(UUID documentId, UUID parsedId, List<TableRow> tables, Instant now) {
        String status = jdbc.sql("SELECT table_status FROM document WHERE id = ? FOR UPDATE").param(documentId)
                .query(String.class).optional().orElse(null);
        if (!"EXTRACTING".equals(status)) {
            return false;
        }
        jdbc.sql("DELETE FROM doc_table WHERE document_id = ?").param(documentId).update();
        int ordinal = 0;
        for (TableRow t : tables) {
            UUID tableId = UUID.randomUUID();
            long invalid = t.facts().stream().filter(f -> !f.valid()).count();
            jdbc.sql("""
                    INSERT INTO doc_table (id, document_id, parsed_id, ordinal, page_no, block_id, bbox, title, unit,
                        table_type, type_source, type_confidence, header_rows, label_cols, fact_count, invalid_count,
                        issues, needs_review, created_at, series_title)
                    VALUES (:id, :doc, :parsed, :ordinal, :page, :block, CAST(:bbox AS jsonb), :title, :unit, :type,
                        :source, :confidence, :headerRows, :labelCols, :facts, :invalid, CAST(:issues AS jsonb),
                        :review, :now,
                        -- 續表系列：去掉「（續）」「(續2)」「(續完)」「continued」
                        nullif(btrim(regexp_replace(coalesce(:title, ''),
                            '[(（]\\s*續[^)）]*[)）]|[(（]?\\s*continued\\s*[)）]?', '', 'gi')), ''))
                    """)
                    .param("id", tableId).param("doc", documentId).param("parsed", parsedId)
                    .param("ordinal", ordinal++).param("page", t.pageNo()).param("block", t.blockId())
                    .param("bbox", t.bboxJson()).param("title", t.title()).param("unit", truncate(t.unit(), 64))
                    .param("type", t.tableType()).param("source", t.typeSource())
                    .param("confidence", t.typeConfidence()).param("headerRows", t.headerRows())
                    .param("labelCols", t.labelCols()).param("facts", t.facts().size()).param("invalid", (int) invalid)
                    .param("issues", json.writeValueAsString(t.issues())).param("review", t.needsReview())
                    .param("now", Timestamp.from(now))
                    .update();
            insertFacts(tableId, documentId, t.facts());
        }
        jdbc.sql("""
                UPDATE document SET table_status = 'EXTRACTED', table_error = NULL, table_parsed_id = :parsed,
                    align_status = 'PENDING'
                WHERE id = :id
                """).param("parsed", parsedId).param("id", documentId).update();
        return true;
    }

    /** 事實批次寫入（一個表格數百格，逐筆 INSERT 太慢）。 */
    private void insertFacts(UUID tableId, UUID documentId, List<FactRow> facts) {
        if (facts.isEmpty()) {
            return;
        }
        MapSqlParameterSource[] batch = facts.stream().map(f -> new MapSqlParameterSource()
                .addValue("table", tableId).addValue("doc", documentId).addValue("row", f.rowNo())
                .addValue("col", f.colNo()).addValue("rowLabels", json.writeValueAsString(f.rowLabels()))
                .addValue("colLabels", json.writeValueAsString(f.colLabels())).addValue("period", f.period())
                .addValue("unit", truncate(f.unit(), 64)).addValue("value", f.value()).addValue("raw", f.raw())
                .addValue("valid", f.valid()).addValue("issue", truncate(f.issue(), 200)))
                .toArray(MapSqlParameterSource[]::new);
        named.batchUpdate("""
                INSERT INTO table_fact (table_id, document_id, row_no, col_no, row_labels, col_labels, period, unit,
                    value, raw, valid, issue)
                VALUES (:table, :doc, :row, :col, CAST(:rowLabels AS jsonb), CAST(:colLabels AS jsonb), :period, :unit,
                    :value, :raw, :valid, :issue)
                """, batch);
    }

    // ---------- 對齊（M3 階段 B） ----------

    /** 領取一份待對齊文件：表格已入庫，對齊 PENDING 或 ALIGNING 租約過期。 */
    @Transactional
    public Optional<AlignClaim> claimAlign(Instant now, Duration lease) {
        Optional<UUID> id = jdbc.sql("""
                UPDATE document SET align_status = 'ALIGNING', align_started_at = :now, align_error = NULL
                WHERE id = (
                    SELECT d.id FROM document d
                    WHERE d.table_status = 'EXTRACTED'
                      AND (d.align_status = 'PENDING'
                           OR (d.align_status = 'ALIGNING' AND d.align_started_at < :expired))
                    ORDER BY d.created_at
                    LIMIT 1
                    FOR UPDATE OF d SKIP LOCKED)
                RETURNING id
                """)
                .param("now", Timestamp.from(now))
                .param("expired", Timestamp.from(now.minus(lease)))
                .query(UUID.class).optional();
        return id.map(docId -> jdbc.sql("""
                SELECT d.id, d.project_id, p.domain FROM document d JOIN project p ON p.id = d.project_id
                WHERE d.id = ?
                """).param(docId).query((rs, n) -> new AlignClaim(rs.getObject("id", UUID.class),
                rs.getObject("project_id", UUID.class), rs.getString("domain"))).single());
    }

    /** 對齊輸入：文件的表格（依序）與事實。 */
    public List<AlignTable> alignInputs(UUID documentId) {
        Map<UUID, String> titles = new java.util.LinkedHashMap<>();
        jdbc.sql("SELECT id, title FROM doc_table WHERE document_id = ? ORDER BY ordinal").param(documentId)
                .query((rs, n) -> titles.put(rs.getObject("id", UUID.class), rs.getString("title"))).list();
        Map<UUID, List<AlignTable.Fact>> facts = new java.util.HashMap<>();
        jdbc.sql("""
                SELECT id, table_id, row_no, row_labels, col_labels, unit, value, period FROM table_fact
                WHERE document_id = ? ORDER BY table_id, row_no, col_no
                """).param(documentId).query((rs, n) -> facts.computeIfAbsent(rs.getObject("table_id", UUID.class),
                        k -> new java.util.ArrayList<>()).add(new AlignTable.Fact(rs.getLong("id"), rs.getInt("row_no"),
                        json.readValue(rs.getString("row_labels"), STRING_LIST),
                        json.readValue(rs.getString("col_labels"), STRING_LIST), rs.getString("unit"),
                        rs.getBigDecimal("value"), rs.getString("period")))).list();
        List<AlignTable> out = new java.util.ArrayList<>();
        titles.forEach((id, title) -> out.add(new AlignTable(id, title, facts.getOrDefault(id, List.of()))));
        return out;
    }

    /**
     * 寫入對齊結果並標記 ALIGNED；途中被重設（定義修改、重新入庫）則捨棄。
     *
     * @return 是否寫入
     */
    @Transactional
    public boolean applyAlignment(UUID documentId, AlignResult result) {
        String status = jdbc.sql("SELECT align_status FROM document WHERE id = ? FOR UPDATE").param(documentId)
                .query(String.class).optional().orElse(null);
        if (!"ALIGNING".equals(status)) {
            return false;
        }
        for (AlignResult.Table t : result.tables()) {
            jdbc.sql("""
                    UPDATE doc_table SET category_code = :code, category_source = :source,
                        category_confidence = :confidence, align_issues = CAST(:issues AS jsonb)
                    WHERE id = :id
                    """).param("code", t.categoryCode()).param("source", t.categorySource())
                    .param("confidence", t.categoryConfidence()).param("issues", json.writeValueAsString(t.issues()))
                    .param("id", t.tableId()).update();
        }
        MapSqlParameterSource[] batch = result.facts().stream().map(f -> new MapSqlParameterSource()
                .addValue("id", f.id()).addValue("dims", json.writeValueAsString(f.dimensions()))
                .addValue("total", f.total()).addValue("std", f.stdValue()).addValue("unit", truncate(f.stdUnit(), 64))
                .addValue("indicator", f.indicator()).addValue("period", f.inheritedPeriod()))
                .toArray(MapSqlParameterSource[]::new);
        if (batch.length > 0) {
            named.batchUpdate("""
                    UPDATE table_fact SET dimensions = CAST(:dims AS jsonb), is_total = :total, std_value = :std,
                        std_unit = :unit, indicator = :indicator,
                        -- 表格本身沒有期間時，繼承文件層期間（只補空值）
                        period = coalesce(period, CAST(:period AS varchar)) WHERE id = :id
                    """, batch);
        }
        jdbc.sql("UPDATE document SET align_status = 'ALIGNED', align_error = NULL WHERE id = ?")
                .param(documentId).update();
        return true;
    }

    /**
     * 表格摘要用的事實（一格一筆，依列、欄排序）。
     *
     * @param value 正規化後的數值（原表單位，不換算）；無法解析為 null
     */
    public record SummaryFact(int rowNo, int colNo, List<String> rowLabels, List<String> colLabels, String period,
                              java.math.BigDecimal value, String unit, boolean total, boolean valid) {
    }

    /** 表格摘要用的表頭資訊。 */
    public record SummaryTable(UUID id, UUID documentId, String title, String seriesTitle, String unit) {
    }

    /** 文件的表格（產生摘要用）。 */
    public List<SummaryTable> summaryTables(UUID documentId) {
        return jdbc.sql("SELECT id, document_id, title, series_title, unit FROM doc_table WHERE document_id = ? ORDER BY ordinal")
                .param(documentId).query((rs, n) -> new SummaryTable(rs.getObject("id", UUID.class),
                        rs.getObject("document_id", UUID.class), rs.getString("title"), rs.getString("series_title"),
                        rs.getString("unit"))).list();
    }

    /** 一張表的事實。 */
    public List<SummaryFact> summaryFacts(UUID tableId) {
        return jdbc.sql("""
                SELECT row_no, col_no, row_labels, col_labels, period, value, unit, is_total, valid FROM table_fact
                WHERE table_id = ? ORDER BY row_no, col_no
                """).param(tableId).query((rs, n) -> new SummaryFact(rs.getInt("row_no"), rs.getInt("col_no"),
                json.readValue(rs.getString("row_labels"), STRING_LIST_SUMMARY),
                json.readValue(rs.getString("col_labels"), STRING_LIST_SUMMARY), rs.getString("period"),
                rs.getBigDecimal("value"), rs.getString("unit"), rs.getBoolean("is_total"), rs.getBoolean("valid")))
                .list();
    }

    /**
     * 表格摘要（檢索附帶用）。
     *
     * @param summaryJson 摘要 JSON（含 highlights）
     */
    public record BlockSummary(UUID tableId, String title, int pageNo, String summaryJson) {
    }

    /** 文件中對應這些 Block 的表格摘要（檢索命中表格切塊時附帶）。 */
    public List<BlockSummary> summariesForBlocks(UUID documentId, List<String> blockIds) {
        if (blockIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT id, coalesce(series_title, title, '') AS title, page_no, summary::text AS s FROM doc_table
                WHERE document_id = :doc AND block_id IN (:blocks) AND summary IS NOT NULL ORDER BY ordinal
                """).param("doc", documentId).param("blocks", blockIds)
                .query((rs, n) -> new BlockSummary(rs.getObject("id", UUID.class), rs.getString("title"),
                        rs.getInt("page_no"), rs.getString("s")))
                .list();
    }

    /** 表格摘要 JSON（尚未產生為 empty）。 */
    public Optional<String> summary(UUID tableId) {
        return jdbc.sql("SELECT summary::text FROM doc_table WHERE id = ? AND summary IS NOT NULL").param(tableId)
                .query(String.class).optional();
    }

    /** 寫入表格摘要。 */
    public void saveSummary(UUID tableId, String summaryJson) {
        jdbc.sql("UPDATE doc_table SET summary = CAST(:s AS jsonb) WHERE id = :id").param("s", summaryJson)
                .param("id", tableId).update();
    }

    /** 對齊完成、但沒有摘要或摘要版本較舊的一張表（補產生用）。 */
    public Optional<SummaryTable> tableNeedingSummary(int version) {
        return jdbc.sql("""
                SELECT x.id, x.document_id, x.title, x.series_title, x.unit FROM doc_table x
                JOIN document d ON d.id = x.document_id
                WHERE d.align_status = 'ALIGNED'
                  AND (x.summary IS NULL OR coalesce((x.summary ->> 'version')::int, 0) < :v)
                ORDER BY x.created_at LIMIT 1
                """).param("v", version).query((rs, n) -> new SummaryTable(rs.getObject("id", UUID.class),
                rs.getObject("document_id", UUID.class), rs.getString("title"), rs.getString("series_title"),
                rs.getString("unit"))).optional();
    }

    /** 有摘要（目前版本、沒有錯誤）但還沒有 highlights 的一張表；只挑有數值的表。 */
    public Optional<UUID> tableNeedingHighlights(int version) {
        return jdbc.sql("""
                SELECT x.id FROM doc_table x
                WHERE x.summary IS NOT NULL AND (x.summary ->> 'version')::int = :v
                  AND x.summary -> 'error' IS NULL AND x.summary -> 'highlights' IS NULL
                  AND coalesce((x.summary ->> 'validFacts')::int, 0) > 0
                ORDER BY x.created_at LIMIT 1
                """).param("v", version).query(UUID.class).optional();
    }

    /** highlights 失敗：記空清單與錯誤類型。 */
    public void markHighlightsFailed(UUID tableId, String error) {
        jdbc.sql("""
                UPDATE doc_table SET summary = summary || jsonb_build_object('highlights', '[]'::jsonb,
                    'highlightError', CAST(:e AS text)) WHERE id = :id
                """).param("e", error).param("id", tableId).update();
    }

    private static final tools.jackson.core.type.TypeReference<List<String>> STRING_LIST_SUMMARY =
            new tools.jackson.core.type.TypeReference<>() {
            };

    /**
     * 寫入（取代）文件層 metadata。
     *
     * @param fieldsJson {欄位: {"source": "RULE", "evidence": "原文"}}
     */
    public void upsertMetadata(UUID documentId, String title, String publisher, String publishDate, String period,
                               String region, String fieldsJson, Instant now) {
        jdbc.sql("""
                INSERT INTO document_metadata (document_id, title, publisher, publish_date, period, region, fields,
                    updated_at)
                VALUES (:doc, :title, :publisher, :publishDate, :period, :region, CAST(:fields AS jsonb), :now)
                ON CONFLICT (document_id) DO UPDATE SET title = EXCLUDED.title, publisher = EXCLUDED.publisher,
                    publish_date = EXCLUDED.publish_date, period = EXCLUDED.period, region = EXCLUDED.region,
                    fields = EXCLUDED.fields, updated_at = EXCLUDED.updated_at
                """).param("doc", documentId).param("title", title).param("publisher", truncate(publisher, 200))
                .param("publishDate", publishDate).param("period", period).param("region", region)
                .param("fields", fieldsJson).param("now", Timestamp.from(now)).update();
    }

    /** 文件層 metadata（沒有為空）：title、publisher、publishDate、period、region、fields。 */
    public Optional<Map<String, Object>> metadata(UUID documentId) {
        return jdbc.sql("""
                SELECT title, publisher, publish_date, period, region, fields FROM document_metadata
                WHERE document_id = ?
                """).param(documentId).query((rs, n) -> {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("title", rs.getString("title"));
            m.put("publisher", rs.getString("publisher"));
            m.put("publishDate", rs.getString("publish_date"));
            m.put("period", rs.getString("period"));
            m.put("region", rs.getString("region"));
            m.put("fields", json.readTree(rs.getString("fields")));
            return m;
        }).optional();
    }

    /** 標記對齊失敗。 */
    public void markAlignFailed(UUID documentId, String error) {
        jdbc.sql("UPDATE document SET align_status = 'FAILED', align_error = :error WHERE id = :id")
                .param("error", error).param("id", documentId).update();
    }

    /**
     * 專案的定義或字典修改：已入庫文件的對齊重設為 PENDING（背景重跑，不重新抽表格）。
     * 尚未處理的待確認標籤一併清除，由重新對齊重新產生（字典補上後已對得到的標籤就不會殘留）。
     */
    @Transactional
    public List<UUID> resetAlign(UUID projectId) {
        jdbc.sql("DELETE FROM alignment_candidate WHERE project_id = ? AND status = 'PENDING'").param(projectId)
                .update();
        // 回傳重設的文件（建立重新對齊的批次任務用）
        return jdbc.sql("""
                UPDATE document SET align_status = 'PENDING', align_error = NULL
                WHERE project_id = ? AND table_status = 'EXTRACTED'
                RETURNING id
                """).param(projectId).query(UUID.class).list();
    }

    /**
     * 只重設表格標題或欄列名含任一標籤文字的文件（字典只新增值時用，其他文件的對齊結果不會變）。
     * 待確認標籤只清掉含這些文字的，由重新對齊重新產生。
     *
     * @param labels 新增的值與同義詞
     * @return 重設的文件
     */
    @Transactional
    public List<UUID> resetAlign(UUID projectId, java.util.Collection<String> labels) {
        if (labels.isEmpty()) {
            return List.of();
        }
        // LIKE 的萬用字元先跳脫，再包成 %標籤%
        String[] patterns = labels.stream()
                .map(l -> "%" + l.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%")
                .toArray(String[]::new);
        named.update("""
                DELETE FROM alignment_candidate WHERE project_id = :project AND status = 'PENDING'
                  AND normalized_label LIKE ANY (:patterns)
                """, new MapSqlParameterSource("project", projectId).addValue("patterns", patterns));
        return named.queryForList("""
                UPDATE document d SET align_status = 'PENDING', align_error = NULL
                WHERE d.project_id = :project AND d.table_status = 'EXTRACTED'
                  AND EXISTS (SELECT 1 FROM doc_table t WHERE t.document_id = d.id
                    AND (coalesce(t.title, '') LIKE ANY (:patterns)
                      OR EXISTS (SELECT 1 FROM table_fact f WHERE f.table_id = t.id
                        AND (f.row_labels::text || f.col_labels::text) LIKE ANY (:patterns))))
                RETURNING d.id
                """, new MapSqlParameterSource("project", projectId).addValue("patterns", patterns), UUID.class);
    }

    /**
     * 圖表轉數據的結果（block_id 以 #/pictures/ 開頭），依圖片 id 合併成文字：
     * 「表名（單位）」一行，之後每列一行「- 列名｜欄名：值；…」。同一份解析結果被多份文件共用時只取一份。
     *
     * @param parsedId 解析結果 id
     * @return 圖片 Block id → 圖表數據文字
     */
    public Map<String, String> chartTexts(UUID parsedId) {
        record Cell(String block, String title, String unit, int row, int col, String rowLabel, String colLabel,
                    String raw) {
        }
        List<Cell> cells = jdbc.sql("""
                SELECT x.block_id, x.title, x.unit, f.row_no, f.col_no, f.row_labels::text AS rl,
                       f.col_labels::text AS cl, f.raw
                FROM doc_table x JOIN table_fact f ON f.table_id = x.id
                WHERE x.parsed_id = ? AND x.block_id LIKE '#/pictures/%'
                  AND x.document_id = (SELECT min(y.document_id::text)::uuid FROM doc_table y
                                       WHERE y.parsed_id = x.parsed_id AND y.block_id = x.block_id)
                ORDER BY x.block_id, f.row_no, f.col_no
                """).param(parsedId).query((rs, n) -> new Cell(rs.getString("block_id"), rs.getString("title"),
                rs.getString("unit"), rs.getInt("row_no"), rs.getInt("col_no"), labels(rs.getString("rl")),
                labels(rs.getString("cl")), rs.getString("raw"))).list();
        Map<String, StringBuilder> out = new java.util.LinkedHashMap<>();
        String lastBlock = null;
        int lastRow = -1;
        for (Cell c : cells) {
            // 一張圖多個圖表（#/pictures/0#1、#2）合併到圖片 id
            String image = c.block().indexOf('#', 2) > 0 ? c.block().substring(0, c.block().indexOf('#', 2)) : c.block();
            StringBuilder sb = out.computeIfAbsent(image, k -> new StringBuilder());
            if (!c.block().equals(lastBlock)) {
                if (!sb.isEmpty()) {
                    sb.append('\n');
                }
                sb.append(c.title() == null ? "" : c.title());
                if (c.unit() != null && (c.title() == null || !c.title().contains(c.unit()))) {
                    sb.append("（單位：").append(c.unit()).append('）');
                }
                lastBlock = c.block();
                lastRow = -1;
            }
            if (c.row() != lastRow) {
                sb.append("\n- ").append(c.rowLabel()).append('｜');
                lastRow = c.row();
            } else {
                sb.append('；');
            }
            sb.append(c.colLabel().isEmpty() ? "" : c.colLabel() + "：").append(c.raw());
        }
        Map<String, String> result = new java.util.LinkedHashMap<>();
        out.forEach((k, v) -> result.put(k, v.toString().strip()));
        return result;
    }

    /**
     * 圖表數據還沒進到切塊時，把該解析結果排回重建索引（建索引早於表格入庫，第一次建時還沒有圖表數據）。
     * 只看「有對應圖片切塊」的圖表，切塊已含「圖表數據：」就不重建，不會反覆觸發。
     *
     * @return 是否排入重建
     */
    public boolean requestChartReindex(UUID parsedId) {
        return jdbc.sql("""
                UPDATE parsed_document p SET index_status = 'PENDING', index_error = NULL
                WHERE p.id = :parsed AND p.index_status = 'INDEXED'
                  AND EXISTS (
                    SELECT 1 FROM doc_table x JOIN document_chunk c ON c.document_id = x.parsed_id
                      AND c.kind = 'IMAGE'
                      AND c.block_ids @> jsonb_build_array('#' || split_part(x.block_id, '#', 2))
                    WHERE x.parsed_id = :parsed AND x.block_id LIKE '#/pictures/%'
                      AND c.content NOT LIKE '%圖表數據：%')
                """).param("parsed", parsedId).update() > 0;
    }

    /** JSON 字串陣列標籤 → 以「 > 」相接。 */
    private String labels(String jsonArray) {
        if (jsonArray == null) {
            return "";
        }
        return String.join(" > ", json.readValue(jsonArray, STRING_LIST));
    }

    /** 累積對不到的標籤：新標籤新增；既有的更新次數（取較大值，重跑對齊不會重複累加）與樣本。已處理的不改狀態。 */
    public void upsertCandidates(UUID projectId, List<CandidateRow> rows, Instant now) {
        io.docrefinery.storage.BatchWriter.run(named, """
                INSERT INTO alignment_candidate (id, project_id, normalized_label, raw_samples, group_label,
                    occurrences, status, updated_at)
                VALUES (:id, :project, :label, CAST(:samples AS jsonb), :group, :n, 'PENDING', :now)
                ON CONFLICT (project_id, normalized_label) DO UPDATE SET
                    occurrences = GREATEST(alignment_candidate.occurrences, EXCLUDED.occurrences),
                    raw_samples = EXCLUDED.raw_samples, updated_at = EXCLUDED.updated_at
                """, lockOrder(rows).stream().map(c -> new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID()).addValue("project", projectId)
                .addValue("label", truncate(c.normalizedLabel(), 200))
                .addValue("samples", json.writeValueAsString(c.rawSamples()))
                .addValue("group", truncate(c.groupLabel(), 200)).addValue("n", c.occurrences())
                .addValue("now", Timestamp.from(now)))
                .toArray(MapSqlParameterSource[]::new));
    }

    /**
     * 批次 upsert 的取鎖順序：依（截斷後的）標籤排序。同專案多份文件同時對齊時，各交易以相同順序鎖同一批列，
     * 不會互相等待成死結（不排序時曾發生 PessimisticLockingFailureException）。
     */
    static List<CandidateRow> lockOrder(List<CandidateRow> rows) {
        return rows.stream()
                .sorted(java.util.Comparator.comparing((CandidateRow c) -> truncate(c.normalizedLabel(), 200),
                        java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder())))
                .toList();
    }

    /** 專案的待確認標籤，依次數多到少。 */
    public List<CandidateRow> candidates(UUID projectId, String status, int limit) {
        return jdbc.sql("""
                SELECT normalized_label, raw_samples, group_label, occurrences, dimension_code, suggested_value, status
                FROM alignment_candidate WHERE project_id = :p AND status = :s
                ORDER BY occurrences DESC, normalized_label LIMIT :limit
                """).param("p", projectId).param("s", status).param("limit", limit)
                .query((rs, n) -> new CandidateRow(rs.getString("normalized_label"),
                        json.readValue(rs.getString("raw_samples"), STRING_LIST), rs.getString("group_label"),
                        rs.getInt("occurrences"), rs.getString("dimension_code"), rs.getString("suggested_value"),
                        rs.getString("status")))
                .list();
    }

    /** 更新待確認標籤的處理結果。 */
    public boolean resolveCandidate(UUID projectId, String label, String status, String dimension, String value,
                                    Instant now) {
        return jdbc.sql("""
                UPDATE alignment_candidate SET status = :status, dimension_code = :dim, suggested_value = :value,
                    updated_at = :now
                WHERE project_id = :p AND normalized_label = :label
                """).param("status", status).param("dim", dimension).param("value", value)
                .param("now", Timestamp.from(now)).param("p", projectId).param("label", label).update() > 0;
    }

    /** 領域沒有表格規則：標記 SKIPPED（之後重新解析或改領域時再領）。 */
    public void markSkipped(UUID documentId, UUID parsedId) {
        jdbc.sql("""
                UPDATE document SET table_status = 'SKIPPED', table_error = NULL, table_parsed_id = :parsed
                WHERE id = :id
                """).param("parsed", parsedId).param("id", documentId).update();
    }

    /** 標記失敗（改回 PENDING 即重跑）。 */
    public void markFailed(UUID documentId, String error) {
        jdbc.sql("UPDATE document SET table_status = 'FAILED', table_error = :error WHERE id = :id")
                .param("error", error).param("id", documentId).update();
    }

    /** 文件的表格狀態與錯誤。 */
    public Optional<Map<String, Object>> status(UUID documentId) {
        return jdbc.sql("SELECT table_status, table_error FROM document WHERE id = ?").param(documentId)
                .query((rs, n) -> {
                    Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("status", rs.getString("table_status"));
                    m.put("error", rs.getString("table_error"));
                    return m;
                }).optional();
    }

    /** 文件的表格清單，依序號。 */
    public List<TableView> tables(UUID documentId) {
        return jdbc.sql("""
                SELECT id, ordinal, page_no, block_id, title, unit, table_type, type_source, type_confidence,
                    fact_count, invalid_count, issues, needs_review
                FROM doc_table WHERE document_id = ? ORDER BY ordinal
                """).param(documentId)
                .query((rs, n) -> new TableView(rs.getObject("id", UUID.class), rs.getInt("ordinal"),
                        rs.getInt("page_no"), rs.getString("block_id"), rs.getString("title"), rs.getString("unit"),
                        rs.getString("table_type"), rs.getString("type_source"), rs.getDouble("type_confidence"),
                        rs.getInt("fact_count"), rs.getInt("invalid_count"),
                        json.readValue(rs.getString("issues"), STRING_LIST), rs.getBoolean("needs_review")))
                .list();
    }

    /**
     * 檢索命中的表格切塊對應的資料表（同文件、同頁範圍、引擎區塊 id 相同）。
     *
     * @return 表格摘要，依頁碼
     */
    public List<TableView> tablesForBlocks(UUID documentId, int pageFrom, int pageTo, List<String> blockIds) {
        if (blockIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT id, ordinal, page_no, block_id, title, unit, coalesce(category_code, table_type) AS table_type,
                    type_source, type_confidence, fact_count, invalid_count, issues, needs_review
                FROM doc_table
                WHERE document_id = :doc AND page_no BETWEEN :from AND :to AND block_id IN (:blocks)
                ORDER BY page_no, ordinal
                """).param("doc", documentId).param("from", pageFrom).param("to", pageTo).param("blocks", blockIds)
                .query((rs, n) -> new TableView(rs.getObject("id", UUID.class), rs.getInt("ordinal"),
                        rs.getInt("page_no"), rs.getString("block_id"), rs.getString("title"), rs.getString("unit"),
                        rs.getString("table_type"), rs.getString("type_source"), rs.getDouble("type_confidence"),
                        rs.getInt("fact_count"), rs.getInt("invalid_count"),
                        json.readValue(rs.getString("issues"), STRING_LIST), rs.getBoolean("needs_review")))
                .list();
    }

    /** 表格的事實，依列、欄。 */
    public List<FactRow> facts(UUID tableId) {
        return jdbc.sql("""
                SELECT row_no, col_no, row_labels, col_labels, period, unit, value, raw, valid, issue
                FROM table_fact WHERE table_id = ? ORDER BY row_no, col_no
                """).param(tableId)
                .query((rs, n) -> new FactRow(rs.getInt("row_no"), rs.getInt("col_no"),
                        json.readValue(rs.getString("row_labels"), STRING_LIST),
                        json.readValue(rs.getString("col_labels"), STRING_LIST), rs.getString("period"),
                        rs.getString("unit"), rs.getBigDecimal("value"), rs.getString("raw"), rs.getBoolean("valid"),
                        rs.getString("issue")))
                .list();
    }

    /**
     * 查詢專案內所有文件的表格摘要清單（供檢視器「附件清單」使用）。
     *
     * @param projectId 專案 id
     * @return 專案內所有已入庫的表格明細清單
     */
    /** 表格重點有「注意：」（LLM 判斷可能抽取有誤）的表格 id。 */
    public java.util.Set<UUID> tablesWithNote(UUID projectId) {
        return new java.util.HashSet<>(jdbc.sql("""
                SELECT t.id FROM doc_table t JOIN document d ON d.id = t.document_id
                WHERE d.project_id = ? AND t.summary::text LIKE '%注意：%'
                """).param(projectId).query(UUID.class).list());
    }

    public List<TableDetail> tablesByProject(UUID projectId) {
        return jdbc.sql("""
                SELECT t.id, t.document_id, t.parsed_id, d.project_id, d.source_name, t.ordinal, t.page_no, t.block_id,
                    t.title, t.unit, t.table_type, t.type_source, t.type_confidence, t.category_code,
                    t.category_source, t.category_confidence, t.header_rows, t.label_cols, t.fact_count,
                    t.invalid_count, t.issues, t.align_issues, t.needs_review
                FROM doc_table t
                JOIN document d ON d.id = t.document_id
                WHERE d.project_id = ?
                ORDER BY d.created_at DESC, d.source_name ASC, t.ordinal ASC
                """).param(projectId)
                .query((rs, n) -> mapTableDetail(rs))
                .list();
    }

    /**
     * 依表格 id 查詢單一表格的完整詮釋資料與所屬文件資訊。
     *
     * @param tableId 表格 id
     * @return 表格明細，不存在時回傳 empty
     */
    public Optional<TableDetail> tableDetail(UUID tableId) {
        return jdbc.sql("""
                SELECT t.id, t.document_id, t.parsed_id, d.project_id, d.source_name, t.ordinal, t.page_no, t.block_id,
                    t.title, t.unit, t.table_type, t.type_source, t.type_confidence, t.category_code,
                    t.category_source, t.category_confidence, t.header_rows, t.label_cols, t.fact_count,
                    t.invalid_count, t.issues, t.align_issues, t.needs_review
                FROM doc_table t
                JOIN document d ON d.id = t.document_id
                WHERE t.id = ?
                """).param(tableId)
                .query((rs, n) -> mapTableDetail(rs))
                .optional();
    }

    /**
     * 依表格 id 查詢所有事實明細（含資料庫主鍵與對齊欄位，供檢視與編輯使用）。
     *
     * @param tableId 表格 id
     * @return 事實明細清單（依列、欄排序）
     */
    public List<FactDetail> factDetails(UUID tableId) {
        return jdbc.sql("""
                SELECT id, row_no, col_no, row_labels, col_labels, period, unit, value, raw, valid, issue,
                    dimensions, is_total, std_value, std_unit, indicator
                FROM table_fact WHERE table_id = ? ORDER BY row_no, col_no, id
                """).param(tableId)
                .query((rs, n) -> {
                    String dimsJson = rs.getString("dimensions");
                    Map<String, String> dims = (dimsJson == null || dimsJson.isBlank())
                            ? Map.of()
                            : json.readValue(dimsJson, STRING_MAP);
                    return new FactDetail(
                            rs.getLong("id"),
                            rs.getInt("row_no"),
                            rs.getInt("col_no"),
                            json.readValue(rs.getString("row_labels"), STRING_LIST),
                            json.readValue(rs.getString("col_labels"), STRING_LIST),
                            rs.getString("period"),
                            rs.getString("unit"),
                            rs.getBigDecimal("value"),
                            rs.getString("raw"),
                            rs.getBoolean("valid"),
                            rs.getString("issue"),
                            dims,
                            rs.getBoolean("is_total"),
                            rs.getBigDecimal("std_value"),
                            rs.getString("std_unit"),
                            rs.getString("indicator"));
                })
                .list();
    }

    /**
     * 人工修正表格詮釋資料與事實明細：更新 doc_table、整批更新 table_fact，並將所屬文件的對齊狀態重設為 PENDING。
     *
     * @param tableId      表格 id
     * @param title        修正後的表名
     * @param unit         修正後的表格單位
     * @param tableType    修正後的表格版面類型
     * @param categoryCode 修正後的專案表格種類代碼
     * @param needsReview  是否仍待人工確認
     * @param facts        修正後的事實清單
     * @return 若表格存在並完成更新則回傳所屬文件 id，否則回傳 empty
     */
    @Transactional
    public Optional<UUID> updateTableAndFacts(UUID tableId, String title, String unit, String tableType,
                                              String categoryCode, boolean needsReview, List<FactRow> facts) {
        Optional<UUID> docIdOpt = jdbc.sql("SELECT document_id FROM doc_table WHERE id = ? FOR UPDATE")
                .param(tableId)
                .query(UUID.class)
                .optional();
        if (docIdOpt.isEmpty()) {
            return Optional.empty();
        }
        UUID documentId = docIdOpt.get();
        List<FactRow> safeFacts = facts == null ? List.of() : facts;
        long invalidCount = safeFacts.stream().filter(f -> !f.valid()).count();

        jdbc.sql("""
                UPDATE doc_table
                SET title = :title,
                    unit = :unit,
                    table_type = :tableType,
                    category_code = :categoryCode,
                    fact_count = :factCount,
                    invalid_count = :invalidCount,
                    needs_review = :needsReview
                WHERE id = :id
                """)
                .param("title", title == null || title.isBlank() ? null : title.strip())
                .param("unit", unit == null || unit.isBlank() ? null : truncate(unit.strip(), 64))
                .param("tableType", tableType == null || tableType.isBlank() ? null : tableType.strip())
                .param("categoryCode", categoryCode == null || categoryCode.isBlank() ? null : categoryCode.strip())
                .param("factCount", safeFacts.size())
                .param("invalidCount", (int) invalidCount)
                .param("needsReview", needsReview)
                .param("id", tableId)
                .update();

        jdbc.sql("DELETE FROM table_fact WHERE table_id = ?").param(tableId).update();
        insertFacts(tableId, documentId, safeFacts);

        // 重設該文件的對齊狀態為 PENDING，讓 TableAlignWorker 依修正後的標籤與數值重新對齊維度與標準單位
        jdbc.sql("""
                UPDATE document SET align_status = 'PENDING', align_error = NULL
                WHERE id = ?
                """).param(documentId).update();

        return Optional.of(documentId);
    }

    /** 將 ResultSet 映射為 TableDetail 物件。 */
    private TableDetail mapTableDetail(java.sql.ResultSet rs) throws java.sql.SQLException {
        String issuesJson = rs.getString("issues");
        String alignIssuesJson = rs.getString("align_issues");
        return new TableDetail(
                rs.getObject("id", UUID.class),
                rs.getObject("document_id", UUID.class),
                rs.getObject("parsed_id", UUID.class),
                rs.getObject("project_id", UUID.class),
                rs.getString("source_name"),
                rs.getInt("ordinal"),
                rs.getInt("page_no"),
                rs.getString("block_id"),
                rs.getString("title"),
                rs.getString("unit"),
                rs.getString("table_type"),
                rs.getString("type_source"),
                rs.getDouble("type_confidence"),
                rs.getString("category_code"),
                rs.getString("category_source"),
                (Double) rs.getObject("category_confidence"),
                rs.getInt("header_rows"),
                rs.getInt("label_cols"),
                rs.getInt("fact_count"),
                rs.getInt("invalid_count"),
                issuesJson == null || issuesJson.isBlank() ? List.of() : json.readValue(issuesJson, STRING_LIST),
                alignIssuesJson == null || alignIssuesJson.isBlank() ? List.of() : json.readValue(alignIssuesJson, STRING_LIST),
                rs.getBoolean("needs_review"));
    }

    /**
     * 建立（或更新）領域檢視 v_fact_&lt;領域&gt;：通用檢視限定該領域。領域代號只允許小寫英數與連字號。
     *
     * @return 檢視名稱
     */
    public String createDomainView(String domainId) {
        if (!DOMAIN_ID.matcher(domainId).matches()) {
            throw new IllegalArgumentException("領域代號不可用於檢視名稱：" + domainId);
        }
        String view = "v_fact_" + domainId.replace('-', '_');
        jdbc.sql("CREATE OR REPLACE VIEW " + view + " AS SELECT * FROM v_table_fact WHERE domain = '" + domainId
                + "'").update();
        return view;
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
