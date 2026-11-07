package io.docrefinery.storage.document;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * 一次上傳的文件（表 document）。上傳當下建立，id 對外使用；解析結果經 taskId → parse_task.document_id 取得。
 */
@Entity
@Table(name = "document")
public class DocumentEntity {

    /** 預設專案 id（V5 建立）。 */
    public static final UUID DEFAULT_PROJECT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "project_id", nullable = false)
    private UUID projectId;

    @Column(name = "source_name", nullable = false)
    private String sourceName;

    @Column(name = "content_type")
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "source_sha256", nullable = false)
    private String sourceSha256;

    @Column(name = "task_id", nullable = false)
    private UUID taskId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** JPA 用。 */
    protected DocumentEntity() {
    }

    /** 建立文件，id 自動產生。 */
    public static DocumentEntity of(String tenantId, UUID projectId, String sourceName, String contentType,
            long sizeBytes, String sourceSha256, UUID taskId, Instant now) {
        DocumentEntity d = new DocumentEntity();
        d.id = UUID.randomUUID();
        d.tenantId = tenantId;
        d.projectId = projectId;
        d.sourceName = sourceName;
        d.contentType = contentType;
        d.sizeBytes = sizeBytes;
        d.sourceSha256 = sourceSha256;
        d.taskId = taskId;
        d.createdAt = now;
        return d;
    }

    /** 改指向新的解析任務（舊解析結構版本過期或失敗時重新解析，文件 id 不變）。 */
    public void relinkTask(UUID newTaskId) {
        this.taskId = newTaskId;
    }

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public UUID getProjectId() {
        return projectId;
    }

    public String getSourceName() {
        return sourceName;
    }

    public UUID getTaskId() {
        return taskId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
