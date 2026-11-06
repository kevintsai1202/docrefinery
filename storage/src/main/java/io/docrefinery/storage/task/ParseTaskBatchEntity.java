package io.docrefinery.storage.task;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 分批解析的單批結果。任務重試時從最後一批之後續跑；全部合併成功後刪除。
 */
@Entity
@Table(name = "parse_task_batch")
public class ParseTaskBatchEntity {

    @Id
    private UUID id;

    @Column(name = "task_id", nullable = false)
    private UUID taskId;

    /** 批次序號，從 0 起。 */
    @Column(name = "batch_no", nullable = false)
    private int batchNo;

    @Column(name = "first_page", nullable = false)
    private int firstPage;

    @Column(name = "last_page", nullable = false)
    private int lastPage;

    /** 該批的 UnifiedDoc JSON。 */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String content;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** JPA 用。 */
    protected ParseTaskBatchEntity() {
    }

    /**
     * 建立單批結果。
     *
     * @param taskId      所屬任務
     * @param batchNo     批次序號（0 起）
     * @param firstPage   起始頁（含）
     * @param lastPage    結束頁（含）
     * @param contentJson 該批 UnifiedDoc JSON
     * @param now         建立時間
     */
    public static ParseTaskBatchEntity of(UUID taskId, int batchNo, int firstPage, int lastPage,
                                          String contentJson, Instant now) {
        ParseTaskBatchEntity b = new ParseTaskBatchEntity();
        b.id = UUID.randomUUID();
        b.taskId = taskId;
        b.batchNo = batchNo;
        b.firstPage = firstPage;
        b.lastPage = lastPage;
        b.content = contentJson;
        b.createdAt = now;
        return b;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTaskId() {
        return taskId;
    }

    public int getBatchNo() {
        return batchNo;
    }

    public int getFirstPage() {
        return firstPage;
    }

    public int getLastPage() {
        return lastPage;
    }

    public String getContent() {
        return content;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
