package io.docrefinery.storage.document;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 文件存取。
 */
public interface DocumentRepository extends JpaRepository<DocumentEntity, UUID> {

    /** 同專案、同內容的既有文件（重複檔案不上傳的判斷）。 */
    Optional<DocumentEntity> findFirstByTenantIdAndProjectIdAndSourceSha256OrderByCreatedAtAsc(String tenantId,
            UUID projectId, String sourceSha256);

    /**
     * 文件對應的解析結果 id：文件存在但尚未解析完成時 parsedDocumentId 為 null；文件不存在（或不同租戶）回 empty。
     */
    @Query("""
            SELECT new io.docrefinery.storage.document.DocumentRef(d.id, d.projectId, d.taskId, t.parsedDocumentId)
            FROM DocumentEntity d, io.docrefinery.storage.task.ParseTaskEntity t
            WHERE d.id = :id AND d.tenantId = :tenantId AND t.id = d.taskId
            """)
    Optional<DocumentRef> findRef(@Param("id") UUID id, @Param("tenantId") String tenantId);
}
