package io.docrefinery.storage.task;

import io.docrefinery.core.task.TaskStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * 解析任務。狀態變更一律透過本類別的方法，方法內以 {@link TaskStatus#requireTransitionTo} 檢查轉移合法。
 *
 * <p>使用注意：不要把載入的實體帶出交易、跨外部 HTTP 呼叫後再存回（@Version 會衝突）；
 * 每次更新都在短交易內依 id 重新讀取。
 */
@Entity
@Table(name = "parse_task")
public class ParseTaskEntity {

    /** last_error 最多保留的字元數，避免引擎回傳超長訊息。 */
    static final int MAX_ERROR_LENGTH = 4000;

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "source_name", nullable = false)
    private String sourceName;

    @Column(name = "source_sha256", nullable = false, length = 64)
    private String sourceSha256;

    @Column(name = "content_type")
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    /** 原始檔在物件儲存的鍵。 */
    @Column(name = "object_key", nullable = false)
    private String objectKey;

    @Column(nullable = false)
    private String engine;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TaskStatus status;

    /** 已開始解析的次數（含租約過期被重新認領）。 */
    @Column(nullable = false)
    private int attempts;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;

    /** 每批送給引擎的頁數。 */
    @Column(name = "batch_size", nullable = false)
    private int batchSize;

    /** 總頁數；非 PDF 或尚未讀取時為 null。 */
    @Column(name = "total_pages")
    private Integer totalPages;

    /** 已完成到第幾頁（分批進度）。 */
    @Column(name = "pages_done", nullable = false)
    private int pagesDone;

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    /** 解析中租約到期時間；過期代表 worker 可能已當掉，可被重新認領。 */
    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    /** 解析完成後指向 parsed_document。 */
    @Column(name = "document_id")
    private UUID parsedDocumentId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    /** JPA 用。 */
    protected ParseTaskEntity() {
    }

    /**
     * 建立排隊中的任務。
     *
     * @param tenantId    租戶（M2a 固定 default）
     * @param sourceName  原始檔名
     * @param sha256      原始檔內容雜湊
     * @param contentType MIME 類型
     * @param sizeBytes   檔案大小
     * @param objectKey   原始檔在物件儲存的鍵
     * @param engine      解析引擎名稱
     * @param batchSize   每批頁數
     * @param maxAttempts 最多嘗試次數
     * @param now         建立時間
     */
    public static ParseTaskEntity queued(String tenantId, String sourceName, String sha256, String contentType,
                                         long sizeBytes, String objectKey, String engine, int batchSize,
                                         int maxAttempts, Instant now) {
        ParseTaskEntity t = new ParseTaskEntity();
        t.id = UUID.randomUUID();
        t.tenantId = tenantId;
        t.sourceName = sourceName;
        t.sourceSha256 = sha256;
        t.contentType = contentType;
        t.sizeBytes = sizeBytes;
        t.objectKey = objectKey;
        t.engine = engine;
        t.status = TaskStatus.QUEUED;
        t.batchSize = batchSize;
        t.maxAttempts = maxAttempts;
        t.createdAt = now;
        t.updatedAt = now;
        return t;
    }

    /**
     * 解析快取命中：直接以 PARSED 建立並指向既有結果，不呼叫引擎。
     *
     * @param parsedDocumentId 既有的 parsed_document id
     * @param pageCount  既有結果的頁數
     */
    public static ParseTaskEntity parsedFromCache(String tenantId, String sourceName, String sha256,
                                                  String contentType, long sizeBytes, String objectKey,
                                                  String engine, UUID parsedDocumentId, int pageCount, Instant now) {
        ParseTaskEntity t = queued(tenantId, sourceName, sha256, contentType, sizeBytes, objectKey, engine,
                0, 0, now);
        t.status = TaskStatus.PARSED;
        t.parsedDocumentId = parsedDocumentId;
        t.totalPages = pageCount;
        t.pagesDone = pageCount;
        return t;
    }

    /** 開始（或重新認領後繼續）解析：嘗試次數加一並取得租約。 */
    public void startParsing(Instant now, Duration lease) {
        status.requireTransitionTo(TaskStatus.PARSING);
        status = TaskStatus.PARSING;
        attempts++;
        leaseExpiresAt = now.plus(lease);
        updatedAt = now;
    }

    /** 記錄總頁數。 */
    public void planPages(Integer totalPages, Instant now) {
        this.totalPages = totalPages;
        updatedAt = now;
    }

    /** 一批完成：更新進度並續租。 */
    public void batchCompleted(int lastPage, Instant now, Duration lease) {
        requireParsing();
        pagesDone = lastPage;
        leaseExpiresAt = now.plus(lease);
        updatedAt = now;
    }

    /** 全部完成，指向合併後的解析結果。 */
    public void completed(UUID parsedDocumentId, Instant now) {
        status.requireTransitionTo(TaskStatus.PARSED);
        status = TaskStatus.PARSED;
        this.parsedDocumentId = parsedDocumentId;
        if (totalPages != null) {
            pagesDone = totalPages;
        }
        leaseExpiresAt = null;
        lastError = null;
        updatedAt = now;
    }

    /** 本次嘗試失敗：次數未用完退回排隊（已完成批次保留），用完則轉 FAILED。 */
    public void failedAttempt(String error, Instant now) {
        TaskStatus next = attemptsExhausted() ? TaskStatus.FAILED : TaskStatus.QUEUED;
        status.requireTransitionTo(next);
        status = next;
        lastError = truncate(error);
        leaseExpiresAt = null;
        updatedAt = now;
    }

    /** 嘗試次數是否已用完。 */
    public boolean attemptsExhausted() {
        return attempts >= maxAttempts;
    }

    private void requireParsing() {
        if (status != TaskStatus.PARSING) {
            throw new IllegalStateException("任務不在解析中：" + status);
        }
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= MAX_ERROR_LENGTH ? s : s.substring(0, MAX_ERROR_LENGTH);
    }

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getSourceName() {
        return sourceName;
    }

    public String getSourceSha256() {
        return sourceSha256;
    }

    public String getContentType() {
        return contentType;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getObjectKey() {
        return objectKey;
    }

    public String getEngine() {
        return engine;
    }

    public TaskStatus getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public Integer getTotalPages() {
        return totalPages;
    }

    public int getPagesDone() {
        return pagesDone;
    }

    public String getLastError() {
        return lastError;
    }

    public Instant getLeaseExpiresAt() {
        return leaseExpiresAt;
    }

    public UUID getParsedDocumentId() {
        return parsedDocumentId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
