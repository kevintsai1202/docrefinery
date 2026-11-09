package io.docrefinery.storage.audit;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 稽核發現的存取（第一項：表內加總一致性）。重跑時以穩定位置 upsert，保留人工覆核狀態與原因判斷；
 * 這次沒再出現的發現刪除。
 */
@Component
public class AuditStore {

    /** 稽核種類：表內合計≠細項加總。 */
    public static final String SUM_MISMATCH = "SUM_MISMATCH";

    private final JdbcClient jdbc;

    public AuditStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 要稽核的表格（已對齊的文件）。 */
    public record TableRef(UUID id, UUID documentId, String blockId, int pageNo, String title) {
    }

    /** 新找到的發現（detail 為 JSON 字串）。 */
    public record NewFinding(UUID tableId, UUID documentId, String blockId, int pageNo, String kind, String axis,
                             int row, int col, String detail) {
    }

    /** 列表用的發現。 */
    public record Finding(UUID id, UUID documentId, UUID tableId, String sourceName, String title, int pageNo,
                          String kind, String axis, int row, int col, String detail, String cause, Double confidence,
                          String status, String note, String llmVerdict, String llmReason, String llmSuggest) {
    }

    /** LLM 看原表確認要用的資料：表格位置（頁碼、bbox JSON）與原檔物件鍵（非 PDF 為 null）。 */
    public record VerifyTarget(Finding finding, int pageNo, String bboxJson, String objectKey) {
    }

    /** 稽核資料指紋：已對齊文件的表格數、事實數、最後建立時間。 */
    public String fingerprint(UUID projectId) {
        return jdbc.sql("""
                SELECT count(*) || ':' || coalesce(sum(t.fact_count), 0) || ':' || coalesce(max(t.created_at)::text, '')
                FROM doc_table t JOIN document d ON d.id = t.document_id
                WHERE d.project_id = ? AND d.align_status = 'ALIGNED'
                """).param(projectId).query(String.class).single();
    }

    /** 上次稽核的指紋。 */
    public Optional<String> ranFingerprint(UUID projectId) {
        return jdbc.sql("SELECT fingerprint FROM audit_run WHERE project_id = ?").param(projectId)
                .query(String.class).optional();
    }

    /** 上次稽核的摘要（ran_at、tables、findings）。 */
    public Optional<Map<String, Object>> runInfo(UUID projectId) {
        return jdbc.sql("SELECT ran_at, tables, findings FROM audit_run WHERE project_id = ?").param(projectId)
                .query().listOfRows().stream().findFirst();
    }

    /** 所有專案 id。 */
    public List<UUID> projects() {
        return jdbc.sql("SELECT id FROM project ORDER BY created_at").query(UUID.class).list();
    }

    /** 專案中要稽核的表格。 */
    public List<TableRef> tables(UUID projectId) {
        return jdbc.sql("""
                SELECT t.id, t.document_id, t.block_id, t.page_no, t.title
                FROM doc_table t JOIN document d ON d.id = t.document_id
                WHERE d.project_id = ? AND d.align_status = 'ALIGNED'
                ORDER BY d.created_at, t.ordinal
                """).param(projectId).query((rs, n) -> new TableRef(rs.getObject("id", UUID.class),
                rs.getObject("document_id", UUID.class), rs.getString("block_id"), rs.getInt("page_no"),
                rs.getString("title"))).list();
    }

    /**
     * 寫入這次的發現：同位置的保留狀態與原因（detail 改變時清掉原因重判）；沒再出現的刪除；記錄指紋。
     *
     * @return 寫入後的發現數
     */
    @Transactional
    public int replace(UUID projectId, List<NewFinding> found, String fingerprint, int tables, Instant now) {
        Timestamp ts = Timestamp.from(now);
        List<UUID> seen = new java.util.ArrayList<>();
        for (NewFinding f : found) {
            UUID id = jdbc.sql("""
                    INSERT INTO audit_finding (id, project_id, document_id, table_id, block_id, kind, axis, row_no,
                        col_no, page_no, detail, created_at)
                    VALUES (gen_random_uuid(), :p, :doc, :tbl, :blk, :kind, :axis, :row, :col, :page,
                        CAST(:detail AS jsonb), :now)
                    ON CONFLICT (document_id, block_id, kind, axis, row_no, col_no) DO UPDATE SET
                        table_id = EXCLUDED.table_id, page_no = EXCLUDED.page_no,
                        status = CASE WHEN audit_finding.detail = EXCLUDED.detail
                            OR audit_finding.status <> 'AUTO_CLEARED' THEN audit_finding.status ELSE 'OPEN' END,
                        cause = CASE WHEN audit_finding.detail = EXCLUDED.detail THEN audit_finding.cause END,
                        confidence = CASE WHEN audit_finding.detail = EXCLUDED.detail THEN audit_finding.confidence END,
                        detail = EXCLUDED.detail
                    RETURNING id
                    """).param("p", projectId).param("doc", f.documentId()).param("tbl", f.tableId())
                    .param("blk", f.blockId()).param("kind", f.kind()).param("axis", f.axis()).param("row", f.row())
                    .param("col", f.col()).param("page", f.pageNo()).param("detail", f.detail()).param("now", ts)
                    .query(UUID.class).single();
            seen.add(id);
        }
        jdbc.sql("DELETE FROM audit_finding WHERE project_id = ? AND NOT (id = ANY (?))")
                .params(projectId, seen.toArray(new UUID[0])).update();
        jdbc.sql("""
                INSERT INTO audit_run (project_id, fingerprint, ran_at, tables, findings) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (project_id) DO UPDATE SET fingerprint = EXCLUDED.fingerprint, ran_at = EXCLUDED.ran_at,
                    tables = EXCLUDED.tables, findings = EXCLUDED.findings
                """).params(projectId, fingerprint, ts, tables, found.size()).update();
        return found.size();
    }

    /** 還沒判斷原因的發現。 */
    public List<Finding> unjudged(UUID projectId, int limit) {
        return query("a.project_id = :p AND a.cause IS NULL", projectId, null, limit);
    }

    /** 單筆發現。 */
    public Optional<Finding> find(UUID id) {
        return query("a.id = :p", id, null, 1).stream().findFirst();
    }

    /** 專案的發現（status 為 null 時全部）。 */
    public List<Finding> list(UUID projectId, String status, int limit) {
        return query("a.project_id = :p AND (CAST(:st AS varchar) IS NULL OR a.status = CAST(:st AS varchar))",
                projectId, status, limit);
    }

    private List<Finding> query(String where, UUID projectId, String status, int limit) {
        return jdbc.sql("""
                SELECT a.id, a.document_id, a.table_id, d.source_name, t.title, a.page_no, a.kind, a.axis, a.row_no,
                    a.col_no, a.detail::text AS detail, a.cause, a.confidence, a.status, a.note,
                    a.llm_verdict, a.llm_reason, a.llm_suggest::text AS llm_suggest
                FROM audit_finding a JOIN document d ON d.id = a.document_id JOIN doc_table t ON t.id = a.table_id
                WHERE %s
                ORDER BY CASE a.status WHEN 'OPEN' THEN 0 WHEN 'CONFIRMED' THEN 1 ELSE 2 END, d.source_name, a.page_no,
                    a.row_no, a.col_no
                LIMIT :lim
                """.formatted(where)).param("p", projectId).param("st", status).param("lim", limit)
                .query((rs, n) -> new Finding(rs.getObject("id", UUID.class), rs.getObject("document_id", UUID.class),
                        rs.getObject("table_id", UUID.class), rs.getString("source_name"), rs.getString("title"),
                        rs.getInt("page_no"), rs.getString("kind"), rs.getString("axis"), rs.getInt("row_no"),
                        rs.getInt("col_no"), rs.getString("detail"), rs.getString("cause"),
                        (Double) rs.getObject("confidence"), rs.getString("status"), rs.getString("note"),
                        rs.getString("llm_verdict"), rs.getString("llm_reason"), rs.getString("llm_suggest")))
                .list();
    }

    /**
     * 待 LLM 看原表確認的發現：仍待覆核（OPEN）、已判過原因、不是「細項不全」（跨頁問題，單頁截圖判斷不了）、還沒確認過。
     * 只取 PDF 原檔的（截圖需要）。
     */
    public List<VerifyTarget> toVerify(UUID projectId, int limit) {
        List<Finding> fs = query("a.project_id = :p AND a.status = 'OPEN' AND a.cause IS NOT NULL "
                + "AND a.cause <> 'INCOMPLETE' AND a.llm_checked_at IS NULL", projectId, null, limit);
        return fs.stream().map(f -> jdbc.sql("""
                SELECT COALESCE(t.page_no, a.page_no) AS page_no, t.bbox::text AS bbox,
                    CASE WHEN lower(k.source_name) LIKE '%.pdf' THEN k.object_key END AS object_key
                FROM audit_finding a JOIN doc_table t ON t.id = a.table_id JOIN document d ON d.id = a.document_id
                JOIN parse_task k ON k.id = d.task_id WHERE a.id = ?
                """).param(f.id()).query((rs, n) -> new VerifyTarget(f, rs.getInt("page_no"), rs.getString("bbox"),
                        rs.getString("object_key"))).single()).toList();
    }

    /** 寫入 LLM 確認結果；status 只在仍是 OPEN 時改（不覆蓋人工覆核）。 */
    public void verify(UUID id, String verdict, String reason, String suggestJson, String status, Instant now) {
        jdbc.sql("""
                UPDATE audit_finding SET llm_verdict = ?, llm_reason = ?, llm_suggest = CAST(? AS jsonb), llm_checked_at = ?,
                    status = CASE WHEN status = 'OPEN' THEN ? ELSE status END
                WHERE id = ?
                """).params(verdict, reason, suggestJson, Timestamp.from(now), status, id).update();
    }

    /**
     * 採用 LLM 的建議修正：把建議值寫回該表格的事實（保留原始文字 raw，issue 記下原值），發現標為 CONFIRMED。
     *
     * @param cells 每格 {row, col, value}
     * @return 改到的事實筆數
     */
    @Transactional
    public int adopt(UUID findingId, List<Map<String, Object>> cells, Instant now) {
        UUID tableId = jdbc.sql("SELECT table_id FROM audit_finding WHERE id = ?").param(findingId).query(UUID.class).single();
        int n = 0;
        for (Map<String, Object> c : cells) {
            n += jdbc.sql("""
                    UPDATE table_fact SET issue = left('人工採用 LLM 建議修正（原值 ' || COALESCE(value::text, raw) || '）', 200),
                        value = CAST(? AS numeric)
                    WHERE table_id = ? AND row_no = ? AND col_no = ?
                    """).params(String.valueOf(c.get("value")), tableId, ((Number) c.get("row")).intValue(),
                    ((Number) c.get("col")).intValue()).update();
        }
        jdbc.sql("UPDATE audit_finding SET status = 'CONFIRMED', note = '已採用 LLM 建議修正', reviewed_at = ? WHERE id = ?")
                .params(Timestamp.from(now), findingId).update();
        return n;
    }

    /** 寫入原因判斷；status 只在仍是 OPEN 時改（不覆蓋人工覆核）。 */
    public void judge(UUID id, String cause, double confidence, String status) {
        jdbc.sql("""
                UPDATE audit_finding SET cause = ?, confidence = ?, status = CASE WHEN status = 'OPEN' THEN ? ELSE status END
                WHERE id = ?
                """).params(cause, confidence, status, id).update();
    }

    /** 人工覆核。 */
    public boolean review(UUID id, String status, String note, Instant now) {
        return jdbc.sql("UPDATE audit_finding SET status = ?, note = ?, reviewed_at = ? WHERE id = ?")
                .params(status, note, Timestamp.from(now), id).update() > 0;
    }

    /** 各狀態數量。 */
    public Map<String, Integer> counts(UUID projectId) {
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        jdbc.sql("SELECT status, count(*) AS n FROM audit_finding WHERE project_id = ? GROUP BY status ORDER BY status")
                .param(projectId).query((rs, n) -> out.put(rs.getString("status"), rs.getInt("n"))).list();
        return out;
    }

    /**
     * 跨表數值差異（資訊性，不算錯：修正版、不同口徑都可能不同）：同指標、期間、維度、標準單位卻有不同數值。
     */
    public List<Map<String, Object>> crossTable(UUID projectId, int limit) {
        return jdbc.sql("""
                SELECT f.indicator, f.period, f.dimensions::text AS dimensions, f.std_unit,
                    array_agg(DISTINCT f.std_value ORDER BY f.std_value)::text AS "values",
                    count(DISTINCT f.document_id) AS documents
                FROM table_fact f JOIN document d ON d.id = f.document_id
                WHERE d.project_id = ? AND f.valid AND f.std_value IS NOT NULL AND f.indicator IS NOT NULL
                    AND f.period IS NOT NULL
                GROUP BY f.indicator, f.period, f.dimensions, f.std_unit
                HAVING count(DISTINCT f.std_value) > 1 AND count(DISTINCT f.document_id) > 1
                ORDER BY f.indicator, f.period
                LIMIT ?
                """).params(projectId, limit).query().listOfRows();
    }
}
