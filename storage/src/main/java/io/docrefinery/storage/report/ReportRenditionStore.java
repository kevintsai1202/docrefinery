package io.docrefinery.storage.report;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 查詢的產出（report_rendition）：同一個查詢照不同範本多產幾份。
 * 排隊（QUEUED）→ 背景工作在查詢結束後認領（RUNNING）→ 完成（DONE）或失敗（FAILED）。
 */
@Component
public class ReportRenditionStore {

    private final JdbcClient jdbc;

    public ReportRenditionStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 一份產出。
     *
     * @param specJson 完成時的版面 JSON，其他狀態為 null
     * @param note     驗證說明或失敗原因
     */
    public record Row(UUID id, UUID runId, String kind, String templateKey, String theme, String status,
                      String specJson, String note, Instant createdAt, Instant updatedAt) {
    }

    private static final String COLS = "id, run_id, kind, template_key, theme, status, spec::text AS spec, note, created_at, updated_at";

    /**
     * 排入一份產出；同一組合已存在時不重複（regenerate＝true 時重設為排隊，重新產生）。
     */
    public void request(UUID runId, String kind, String templateKey, String theme, boolean regenerate, Instant now) {
        jdbc.sql("""
                INSERT INTO report_rendition (id, run_id, kind, template_key, theme, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'QUEUED', ?, ?)
                ON CONFLICT ON CONSTRAINT uq_report_rendition DO UPDATE
                    SET status = 'QUEUED', spec = NULL, note = NULL, updated_at = EXCLUDED.updated_at
                    WHERE ? AND report_rendition.status IN ('DONE', 'FAILED')
                """).params(UUID.randomUUID(), runId, kind, templateKey, theme, Timestamp.from(now), Timestamp.from(now),
                regenerate).update();
    }

    /** 一個查詢的所有產出（依建立順序）。 */
    public List<Row> list(UUID runId) {
        return jdbc.sql("SELECT " + COLS + " FROM report_rendition WHERE run_id = ? ORDER BY created_at, template_key")
                .param(runId).query(ReportRenditionStore::row).list();
    }

    /**
     * 認領下一份可以產生的：排隊中、而且查詢已結束（提問時就勾選的，要等查詢跑完）。多個工作同時認領不會拿到同一份。
     */
    public Optional<Row> claimNext(Instant now) {
        return jdbc.sql("""
                UPDATE report_rendition SET status = 'RUNNING', updated_at = ?
                WHERE id = (SELECT r.id FROM report_rendition r JOIN query_run q ON q.id = r.run_id
                            WHERE r.status = 'QUEUED' AND q.status <> 'RUNNING'
                            ORDER BY r.created_at LIMIT 1 FOR UPDATE OF r SKIP LOCKED)
                RETURNING
                """ + COLS).param(Timestamp.from(now)).query(ReportRenditionStore::row).optional();
    }

    /** 記錄結果。 */
    public void finish(UUID id, String status, String specJson, String note, Instant now) {
        jdbc.sql("UPDATE report_rendition SET status = ?, spec = CAST(? AS jsonb), note = ?, updated_at = ? WHERE id = ?")
                .params(status, specJson, note, Timestamp.from(now), id).update();
    }

    /** 產生到一半中斷（重啟、當機）的放回排隊；回傳筆數。 */
    public int resetStale(Instant before, Instant now) {
        return jdbc.sql("UPDATE report_rendition SET status = 'QUEUED', updated_at = ? WHERE status = 'RUNNING' AND updated_at < ?")
                .params(Timestamp.from(now), Timestamp.from(before)).update();
    }

    private static Row row(ResultSet rs, int n) throws SQLException {
        return new Row(rs.getObject("id", UUID.class), rs.getObject("run_id", UUID.class), rs.getString("kind"),
                rs.getString("template_key"), rs.getString("theme"), rs.getString("status"), rs.getString("spec"),
                rs.getString("note"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }
}
