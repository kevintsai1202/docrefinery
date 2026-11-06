package io.docrefinery.storage.document;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 解析結果存取。
 */
public interface ParsedDocumentRepository extends JpaRepository<ParsedDocumentEntity, UUID> {

    /** 依解析快取鍵查詢。 */
    Optional<ParsedDocumentEntity> findByTenantIdAndSourceSha256AndEngineAndSchemaVersion(
            String tenantId, String sourceSha256, String engine, String schemaVersion);
}
