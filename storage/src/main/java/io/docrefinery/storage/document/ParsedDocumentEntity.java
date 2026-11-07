package io.docrefinery.storage.document;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 解析結果（合併後的 UnifiedDoc），同時作為解析快取：
 * 同租戶、同內容雜湊、同引擎、同結構版本只存一筆。
 */
@Entity
@Table(name = "parsed_document")
public class ParsedDocumentEntity {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "source_sha256", nullable = false, length = 64)
    private String sourceSha256;

    @Column(name = "source_name", nullable = false)
    private String sourceName;

    @Column(nullable = false)
    private String engine;

    @Column(name = "engine_version")
    private String engineVersion;

    @Column(name = "schema_version", nullable = false)
    private String schemaVersion;

    @Column(name = "page_count", nullable = false)
    private int pageCount;

    /** 引擎回報的非致命問題數（UnifiedDoc.issues）。 */
    @Column(name = "issue_count", nullable = false)
    private int issueCount;

    /** UnifiedDoc JSON。 */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String content;

    /** 解析問題 JSON 陣列：資料庫產生欄位（由 content 取出），唯讀。 */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(insertable = false, updatable = false, columnDefinition = "jsonb")
    private String issues;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** JPA 用。 */
    protected ParsedDocumentEntity() {
    }

    /** 建立解析結果。 */
    public static ParsedDocumentEntity of(String tenantId, String sourceSha256, String sourceName, String engine,
                                          String engineVersion, String schemaVersion, int pageCount,
                                          int issueCount, String contentJson, Instant now) {
        ParsedDocumentEntity d = new ParsedDocumentEntity();
        d.id = UUID.randomUUID();
        d.tenantId = tenantId;
        d.sourceSha256 = sourceSha256;
        d.sourceName = sourceName;
        d.engine = engine;
        d.engineVersion = engineVersion;
        d.schemaVersion = schemaVersion;
        d.pageCount = pageCount;
        d.issueCount = issueCount;
        d.content = contentJson;
        d.createdAt = now;
        return d;
    }

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getSourceSha256() {
        return sourceSha256;
    }

    public String getSourceName() {
        return sourceName;
    }

    public String getEngine() {
        return engine;
    }

    public String getEngineVersion() {
        return engineVersion;
    }

    public String getSchemaVersion() {
        return schemaVersion;
    }

    public int getPageCount() {
        return pageCount;
    }

    public int getIssueCount() {
        return issueCount;
    }

    public String getContent() {
        return content;
    }

    /**
     * 更新解析結果 JSON 正文（例如使用者在檢視器中人工修正了原始表格儲存格）。
     *
     * @param newContentJson 更新後的 UnifiedDoc JSON 字串
     */
    public void updateContent(String newContentJson) {
        this.content = newContentJson;
    }

    public String getIssues() {
        return issues;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
