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
                        issues, needs_review, created_at)
                    VALUES (:id, :doc, :parsed, :ordinal, :page, :block, CAST(:bbox AS jsonb), :title, :unit, :type,
                        :source, :confidence, :headerRows, :labelCols, :facts, :invalid, CAST(:issues AS jsonb),
                        :review, :now)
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
                SELECT id, table_id, row_labels, col_labels, unit, value FROM table_fact
                WHERE document_id = ? ORDER BY table_id, row_no, col_no
                """).param(documentId).query((rs, n) -> facts.computeIfAbsent(rs.getObject("table_id", UUID.class),
                        k -> new java.util.ArrayList<>()).add(new AlignTable.Fact(rs.getLong("id"),
                        json.readValue(rs.getString("row_labels"), STRING_LIST),
                        json.readValue(rs.getString("col_labels"), STRING_LIST), rs.getString("unit"),
                        rs.getBigDecimal("value")))).list();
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
                .addValue("indicator", f.indicator()))
                .toArray(MapSqlParameterSource[]::new);
        if (batch.length > 0) {
            named.batchUpdate("""
                    UPDATE table_fact SET dimensions = CAST(:dims AS jsonb), is_total = :total, std_value = :std,
                        std_unit = :unit, indicator = :indicator WHERE id = :id
                    """, batch);
        }
        jdbc.sql("UPDATE document SET align_status = 'ALIGNED', align_error = NULL WHERE id = ?")
                .param(documentId).update();
        return true;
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
    public int resetAlign(UUID projectId) {
        jdbc.sql("DELETE FROM alignment_candidate WHERE project_id = ? AND status = 'PENDING'").param(projectId)
                .update();
        return jdbc.sql("""
                UPDATE document SET align_status = 'PENDING', align_error = NULL
                WHERE project_id = ? AND table_status = 'EXTRACTED'
                """).param(projectId).update();
    }

    /** 累積對不到的標籤：新標籤新增；既有的更新次數（取較大值，重跑對齊不會重複累加）與樣本。已處理的不改狀態。 */
    public void upsertCandidates(UUID projectId, List<CandidateRow> rows, Instant now) {
        for (CandidateRow c : rows) {
            jdbc.sql("""
                    INSERT INTO alignment_candidate (id, project_id, normalized_label, raw_samples, group_label,
                        occurrences, status, updated_at)
                    VALUES (:id, :project, :label, CAST(:samples AS jsonb), :group, :n, 'PENDING', :now)
                    ON CONFLICT (project_id, normalized_label) DO UPDATE SET
                        occurrences = GREATEST(alignment_candidate.occurrences, EXCLUDED.occurrences),
                        raw_samples = EXCLUDED.raw_samples, updated_at = EXCLUDED.updated_at
                    """)
                    .param("id", UUID.randomUUID()).param("project", projectId)
                    .param("label", truncate(c.normalizedLabel(), 200))
                    .param("samples", json.writeValueAsString(c.rawSamples()))
                    .param("group", truncate(c.groupLabel(), 200)).param("n", c.occurrences())
                    .param("now", Timestamp.from(now)).update();
        }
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
