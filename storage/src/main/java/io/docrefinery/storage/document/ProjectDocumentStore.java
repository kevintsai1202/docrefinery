package io.docrefinery.storage.document;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 專案文件查詢存取（不載入數 MB 的 {@code parsed_document.content} JSONB 正文）。
 */
@Component
public class ProjectDocumentStore {

    /** 資料庫簡易查詢用戶端。 */
    private final JdbcClient jdbc;

    /**
     * 建構專案文件查詢元件。
     *
     * @param jdbc 資料庫查詢用戶端
     */
    public ProjectDocumentStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 專案下的單一檔案摘要資訊。
     *
     * @param documentId       文件 id
     * @param projectId        專案 id
     * @param sourceName       原始檔名
     * @param sizeBytes        檔案位元組大小
     * @param taskId           解析任務 id
     * @param taskStatus       解析狀態（QUEUED / PARSING / PARSED / FAILED）
     * @param pagesDone        已完成頁數
     * @param totalPages       總頁數（可為 null）
     * @param parsedDocumentId 解析結果 id（尚未解析完成為 null）
     * @param pageCount        解析完成的總頁數（尚未解析完成為 null）
     * @param issueCount       解析問題數（尚未解析完成為 null）
     * @param tableStatus      表格入庫狀態（PENDING / EXTRACTING / EXTRACTED / SKIPPED / FAILED）
     * @param alignStatus      表格對齊狀態（PENDING / ALIGNING / ALIGNED / FAILED）
     * @param tableCount       已入庫的表格數量
     * @param createdAt        上傳建立時間
     */
    public record ProjectDocumentRow(
            UUID documentId,
            UUID projectId,
            String sourceName,
            long sizeBytes,
            UUID taskId,
            String taskStatus,
            int pagesDone,
            Integer totalPages,
            UUID parsedDocumentId,
            Integer pageCount,
            Integer issueCount,
            String tableStatus,
            String alignStatus,
            int tableCount,
            Instant createdAt) {
    }

    /**
     * 依專案與租戶查詢所有已上傳的檔案清單（依建立時間由新到舊排序，同時間則依檔名排序）。
     *
     * @param tenantId  租戶代號
     * @param projectId 專案 id
     * @return 專案下的檔案摘要清單
     */
    public List<ProjectDocumentRow> listByProject(String tenantId, UUID projectId) {
        return jdbc.sql("""
                SELECT d.id AS document_id,
                       d.project_id,
                       d.source_name,
                       d.size_bytes,
                       d.task_id,
                       t.status AS task_status,
                       t.pages_done,
                       t.total_pages,
                       t.document_id AS parsed_document_id,
                       pd.page_count,
                       pd.issue_count,
                       d.table_status,
                       d.align_status,
                       (SELECT count(*) FROM doc_table dt WHERE dt.document_id = d.id) AS table_count,
                       d.created_at
                FROM document d
                JOIN parse_task t ON t.id = d.task_id
                LEFT JOIN parsed_document pd ON pd.id = t.document_id
                WHERE d.tenant_id = :tenant AND d.project_id = :project
                ORDER BY d.created_at DESC, d.source_name ASC
                """)
                .param("tenant", tenantId)
                .param("project", projectId)
                .query((rs, n) -> {
                    Timestamp ts = rs.getTimestamp("created_at");
                    return new ProjectDocumentRow(
                            rs.getObject("document_id", UUID.class),
                            rs.getObject("project_id", UUID.class),
                            rs.getString("source_name"),
                            rs.getLong("size_bytes"),
                            rs.getObject("task_id", UUID.class),
                            rs.getString("task_status"),
                            rs.getInt("pages_done"),
                            (Integer) rs.getObject("total_pages"),
                            rs.getObject("parsed_document_id", UUID.class),
                            (Integer) rs.getObject("page_count"),
                            (Integer) rs.getObject("issue_count"),
                            rs.getString("table_status"),
                            rs.getString("align_status"),
                            rs.getInt("table_count"),
                            ts == null ? null : ts.toInstant());
                })
                .list();
    }
}
