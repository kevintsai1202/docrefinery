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
                UPDATE document SET table_status = 'EXTRACTED', table_error = NULL, table_parsed_id = :parsed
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
