package io.docrefinery.storage.document;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 解析結果存取。
 */
public interface ParsedDocumentRepository extends JpaRepository<ParsedDocumentEntity, UUID> {

    /** 依解析快取鍵查標頭（不含 content）。 */
    @Query("""
            select new io.docrefinery.storage.document.DocumentHeader(
                d.id, d.tenantId, d.sourceSha256, d.sourceName, d.engine, d.engineVersion,
                d.schemaVersion, d.pageCount, d.issues, d.createdAt)
            from ParsedDocumentEntity d
            where d.tenantId = :tenantId and d.sourceSha256 = :sha256
              and d.engine = :engine and d.schemaVersion = :schemaVersion""")
    Optional<DocumentHeader> findHeaderByCacheKey(@Param("tenantId") String tenantId, @Param("sha256") String sha256,
                                                  @Param("engine") String engine,
                                                  @Param("schemaVersion") String schemaVersion);

    /** 只讀標頭（不含 content）；只需中繼資料或解析問題時使用。 */
    @Query("""
            select new io.docrefinery.storage.document.DocumentHeader(
                d.id, d.tenantId, d.sourceSha256, d.sourceName, d.engine, d.engineVersion,
                d.schemaVersion, d.pageCount, d.issues, d.createdAt)
            from ParsedDocumentEntity d where d.id = :id""")
    Optional<DocumentHeader> findHeaderById(@Param("id") UUID id);
}
