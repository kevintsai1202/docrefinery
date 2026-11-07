package io.docrefinery.storage.table;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 抽樣核對（授課簡報 Q1「抽樣人工核對」）：從已入庫、通過驗證的非彙總事實隨機抽樣，由人對照原文核對，
 * 依文件統計正確率。核對紀錄以穩定位置（文件、區塊、列、欄＋原始文字）保存，重新入庫後不會遺失。
 */
@Component
public class FactCheckStore {

    private final JdbcClient jdbc;

    public FactCheckStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 抽樣：隨機挑尚未抽過的事實，建立待核對紀錄。
     *
     * @param documentId 限定文件（null 為整個專案）
     * @param size       筆數
     * @return 新建的紀錄 id
     */
    @Transactional
    public List<UUID> sample(UUID projectId, UUID documentId, int size, Instant now) {
        return jdbc.sql("""
                INSERT INTO fact_check (id, project_id, document_id, page_no, block_id, row_no, col_no, raw, value,
                    snapshot, status, sampled_at)
                SELECT gen_random_uuid(), f.project_id, f.document_id, f.page_no, f.block_id, f.row_no, f.col_no,
                    f.raw, f.value,
                    jsonb_build_object('title', f.title, 'rowLabel', f.row_label, 'colLabel', f.col_label,
                        'indicator', f.indicator, 'period', f.period, 'unit', f.unit, 'dimensions', f.dimensions,
                        'sourceName', f.source_name),
                    'PENDING', :now
                FROM v_table_fact f
                WHERE f.project_id = :project AND f.valid AND NOT f.is_total
                  AND (CAST(:doc AS uuid) IS NULL OR f.document_id = CAST(:doc AS uuid))
                  AND NOT EXISTS (SELECT 1 FROM fact_check c WHERE c.document_id = f.document_id
                        AND c.block_id = f.block_id AND c.row_no = f.row_no AND c.col_no = f.col_no)
                ORDER BY random()
                LIMIT :size
                RETURNING id
                """).param("project", projectId).param("doc", documentId == null ? null : documentId.toString())
                .param("size", size).param("now", Timestamp.from(now)).query(UUID.class).list();
    }

    /** 專案的核對紀錄（可依狀態篩選），附檢視網址需要的文件 id 與頁碼。 */
    public List<Map<String, Object>> list(UUID projectId, String status, int limit) {
        return jdbc.sql("""
                SELECT c.id, c.document_id, c.page_no, c.block_id, c.row_no, c.col_no, c.raw, c.value,
                    c.snapshot::text AS snapshot, c.status, c.corrected, c.note, c.checker, c.sampled_at, c.checked_at
                FROM fact_check c
                WHERE c.project_id = :project AND (CAST(:status AS varchar) IS NULL OR c.status = :status)
                ORDER BY c.sampled_at DESC, c.document_id, c.page_no
                LIMIT :limit
                """).param("project", projectId).param("status", status).param("limit", limit)
                .query().listOfRows();
    }

    /** 記錄核對結果。 */
    public boolean check(UUID projectId, UUID checkId, String status, String corrected, String note, String checker,
                         Instant now) {
        return jdbc.sql("""
                UPDATE fact_check SET status = :status, corrected = :corrected, note = :note, checker = :checker,
                    checked_at = :now
                WHERE id = :id AND project_id = :project
                """).param("status", status).param("corrected", corrected).param("note", note)
                .param("checker", checker).param("now", Timestamp.from(now)).param("id", checkId)
                .param("project", projectId).update() > 0;
    }

    /** 依文件統計：抽樣數、已核對、正確、錯誤、不確定、正確率（已核對中正確的比例）。 */
    public List<Map<String, Object>> summary(UUID projectId) {
        return jdbc.sql("""
                SELECT d.source_name, c.document_id, count(*) AS sampled,
                    count(*) FILTER (WHERE c.status <> 'PENDING') AS checked,
                    count(*) FILTER (WHERE c.status = 'OK') AS ok,
                    count(*) FILTER (WHERE c.status = 'WRONG') AS wrong,
                    count(*) FILTER (WHERE c.status = 'UNSURE') AS unsure,
                    round(100.0 * count(*) FILTER (WHERE c.status = 'OK')
                        / nullif(count(*) FILTER (WHERE c.status IN ('OK', 'WRONG')), 0), 1) AS accuracy
                FROM fact_check c JOIN document d ON d.id = c.document_id
                WHERE c.project_id = ?
                GROUP BY d.source_name, c.document_id ORDER BY d.source_name
                """).param(projectId).query().listOfRows();
    }
}
