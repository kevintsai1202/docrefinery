package io.docrefinery.storage.chunk;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 章節摘要與文件摘要（chunk_digest）與 parsed_document.digest_status 的存取。
 * 切塊 → 所屬章節：chunk_ids @> '["id"]'（jsonb 的 ? 運算子與 JDBC 佔位符衝突，不用）。
 */
@Component
public class ChunkDigestStore {

    /** 摘要層級。 */
    public static final String SECTION = "SECTION";
    public static final String DOCUMENT = "DOCUMENT";

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    /**
     * 摘要用的切塊（含頁碼範圍）。
     *
     * @param headingPath 標題路徑
     * @param blockIds    涵蓋的 Block id（摘要時用來對回含數值的完整表格）
     */
    public record DigestChunk(UUID id, int ordinal, String kind, String content, List<String> headingPath,
                              int pageFrom, int pageTo, List<String> blockIds) {

        /** 不需 Block id 的情況（測試）。 */
        public DigestChunk(UUID id, int ordinal, String kind, String content, List<String> headingPath, int pageFrom,
                int pageTo) {
            this(id, ordinal, kind, content, headingPath, pageFrom, pageTo, List.of());
        }
    }

    /**
     * 要寫入的摘要。
     *
     * @param level         SECTION／DOCUMENT
     * @param ordinal       章節序號（文件摘要為 -1）
     * @param chunkIds      涵蓋的切塊
     * @param tokenEstimate 摘要的估計 token
     * @param sourceTokens  原文的估計 token
     * @param support       Jev：摘要有原文依據的機率（null＝未檢查）
     * @param coverage      Jev：涵蓋原文主要結論的機率（null＝未檢查）
     * @param needsReview   重寫後仍低於門檻
     * @param rewritten     因品質不合格重寫過
     */
    public record DigestRow(String level, int ordinal, List<String> headingPath, List<UUID> chunkIds, int pageFrom,
                            int pageTo, String content, int tokenEstimate, int sourceTokens, float[] embedding,
                            Double support, Double coverage, boolean needsReview, boolean rewritten) {
    }

    /** 已存的摘要（不含向量）。 */
    public record StoredDigest(UUID id, UUID documentId, String level, int ordinal, List<String> headingPath,
                               List<UUID> chunkIds, int pageFrom, int pageTo, String content, int tokenEstimate,
                               int sourceTokens, Double support, Double coverage, boolean needsReview) {
    }

    private final JdbcClient jdbc;
    private final NamedParameterJdbcTemplate named;
    private final JsonMapper json = JsonMapper.builder().build();

    public ChunkDigestStore(JdbcClient jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    /** 領取一份建完索引、待摘要（或租約過期）的解析結果，改為 DIGESTING。 */
    @Transactional
    public Optional<UUID> claimPending(Instant now, Duration lease) {
        return jdbc.sql("""
                UPDATE parsed_document SET digest_status = 'DIGESTING', digest_started_at = :now, digest_error = NULL
                WHERE id = (
                    SELECT id FROM parsed_document
                    WHERE index_status = 'INDEXED'
                      AND (digest_status = 'PENDING'
                           OR (digest_status = 'DIGESTING' AND digest_started_at < :expired))
                    ORDER BY created_at
                    LIMIT 1
                    FOR UPDATE SKIP LOCKED)
                RETURNING id
                """)
                .param("now", Timestamp.from(now))
                .param("expired", Timestamp.from(now.minus(lease)))
                .query(UUID.class).optional();
    }

    /** 解析結果的切塊（依序號）。 */
    public List<DigestChunk> chunks(UUID documentId) {
        return jdbc.sql("""
                SELECT id, ordinal, kind, content, heading_path, page_from, page_to, block_ids FROM document_chunk
                WHERE document_id = ? ORDER BY ordinal
                """).param(documentId)
                .query((rs, n) -> new DigestChunk(rs.getObject("id", UUID.class), rs.getInt("ordinal"),
                        rs.getString("kind"), rs.getString("content"),
                        json.readValue(rs.getString("heading_path"), STRING_LIST), rs.getInt("page_from"),
                        rs.getInt("page_to"), json.readValue(rs.getString("block_ids"), STRING_LIST)))
                .list();
    }

    /**
     * 整批取代摘要並標記 DIGESTED。途中被重設（重建索引把狀態改回 PENDING、刪掉摘要）時捨棄，回傳 false。
     */
    @Transactional
    public boolean replace(UUID documentId, List<DigestRow> rows, String embeddingModel, String model, Instant now) {
        Boolean still = jdbc.sql("SELECT digest_status = 'DIGESTING' FROM parsed_document WHERE id = ? FOR UPDATE")
                .param(documentId).query(Boolean.class).optional().orElse(false);
        if (!still) {
            return false;
        }
        jdbc.sql("DELETE FROM chunk_digest WHERE document_id = ?").param(documentId).update();
        io.docrefinery.storage.BatchWriter.run(named, """
                INSERT INTO chunk_digest (id, document_id, level, ordinal, heading_path, chunk_ids, page_from, page_to,
                    content, char_count, token_estimate, source_tokens, embedding, embedding_model, model, created_at,
                    support, coverage, needs_review, rewritten)
                VALUES (:id, :doc, :level, :ordinal, CAST(:heading AS jsonb), CAST(:chunks AS jsonb), :pageFrom,
                    :pageTo, :content, :chars, :tokens, :sourceTokens, CAST(:embedding AS vector), :embeddingModel,
                    :model, :now, :support, :coverage, :review, :rewritten)
                """, rows.stream().map(r -> new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("doc", documentId)
                .addValue("level", r.level())
                .addValue("ordinal", r.ordinal())
                .addValue("heading", json.writeValueAsString(r.headingPath()))
                .addValue("chunks", json.writeValueAsString(r.chunkIds().stream().map(UUID::toString).toList()))
                .addValue("pageFrom", r.pageFrom())
                .addValue("pageTo", r.pageTo())
                .addValue("content", r.content())
                .addValue("chars", r.content().length())
                .addValue("tokens", r.tokenEstimate())
                .addValue("sourceTokens", r.sourceTokens())
                .addValue("embedding", DocumentChunkStore.vectorLiteral(r.embedding()))
                .addValue("embeddingModel", embeddingModel)
                .addValue("model", model)
                .addValue("now", Timestamp.from(now))
                .addValue("support", r.support())
                .addValue("coverage", r.coverage())
                .addValue("review", r.needsReview())
                .addValue("rewritten", r.rewritten()))
                .toArray(MapSqlParameterSource[]::new));
        jdbc.sql("UPDATE parsed_document SET digest_status = 'DIGESTED', digest_error = NULL WHERE id = ?")
                .param(documentId).update();
        return true;
    }

    /** 標記失敗（不自動重試；把狀態改回 PENDING 可重跑）。 */
    public void markFailed(UUID documentId, String error) {
        jdbc.sql("UPDATE parsed_document SET digest_status = 'FAILED', digest_error = :error WHERE id = :doc")
                .param("error", error).param("doc", documentId).update();
    }

    /** 解析結果的所有摘要（文件摘要在前，章節依序）。 */
    public List<StoredDigest> list(UUID documentId) {
        return jdbc.sql("""
                SELECT * FROM chunk_digest WHERE document_id = ?
                ORDER BY CASE level WHEN 'DOCUMENT' THEN 0 ELSE 1 END, ordinal
                """).param(documentId).query((rs, n) -> map(rs)).list();
    }

    /** 切塊所屬的章節摘要；沒有為 empty。 */
    public Optional<StoredDigest> sectionOf(UUID chunkId) {
        return jdbc.sql("""
                SELECT * FROM chunk_digest WHERE level = 'SECTION' AND chunk_ids @> CAST(:ids AS jsonb) LIMIT 1
                """).param("ids", json.writeValueAsString(List.of(chunkId.toString())))
                .query((rs, n) -> map(rs)).optional();
    }

    private StoredDigest map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new StoredDigest(rs.getObject("id", UUID.class), rs.getObject("document_id", UUID.class),
                rs.getString("level"), rs.getInt("ordinal"), json.readValue(rs.getString("heading_path"), STRING_LIST),
                json.readValue(rs.getString("chunk_ids"), STRING_LIST).stream().map(UUID::fromString).toList(),
                rs.getInt("page_from"), rs.getInt("page_to"), rs.getString("content"), rs.getInt("token_estimate"),
                rs.getInt("source_tokens"), (Double) rs.getObject("support"), (Double) rs.getObject("coverage"),
                rs.getBoolean("needs_review"));
    }

    /**
     * 摘要向量命中。
     *
     * @param documentId 專案內的文件（document.id；共用解析結果時為該專案的那一份）
     * @param score      cosine 相似度
     */
    public record DigestHit(StoredDigest digest, UUID documentId, String sourceName, double score) {
    }

    /**
     * 摘要向量檢索（章節與文件摘要），限定專案；依相似度由高到低，最多 k 筆。
     * 專案範圍在 SQL 內過濾：共用解析結果的其他專案文件不會混入。
     */
    @Transactional
    public List<DigestHit> searchVector(String tenantId, UUID projectId, float[] query, int k) {
        jdbc.sql("SET LOCAL hnsw.iterative_scan = relaxed_order").update();
        jdbc.sql("SET LOCAL hnsw.ef_search = " + Math.max(40, Math.min(1000, k * 2))).update();
        return jdbc.sql("""
                SELECT * FROM (
                    SELECT g.*, d.id AS doc_id, d.source_name AS doc_name,
                        g.embedding <=> CAST(:q AS vector) AS dist
                    FROM chunk_digest g
                    JOIN parse_task t ON t.document_id = g.document_id
                    JOIN document d ON d.task_id = t.id
                    WHERE d.tenant_id = :tenant AND d.project_id = :project
                    ORDER BY g.embedding <=> CAST(:q AS vector) LIMIT :k) r
                ORDER BY r.dist
                """).param("tenant", tenantId).param("project", projectId)
                .param("q", DocumentChunkStore.vectorLiteral(query)).param("k", k)
                .query((rs, n) -> new DigestHit(map(rs), rs.getObject("doc_id", UUID.class), rs.getString("doc_name"),
                        1 - rs.getDouble("dist")))
                .list();
    }

    /** 有尚未做品質檢查的摘要、且已摘要完成的一份解析結果（補檢查用）。 */
    public Optional<UUID> uncheckedDocument() {
        return jdbc.sql("""
                SELECT g.document_id FROM chunk_digest g JOIN parsed_document p ON p.id = g.document_id
                WHERE g.support IS NULL AND p.digest_status = 'DIGESTED' LIMIT 1
                """).query(UUID.class).optional();
    }

    /** 寫入一筆摘要的品質檢查結果。 */
    public void updateQuality(UUID digestId, double support, double coverage, boolean needsReview) {
        jdbc.sql("UPDATE chunk_digest SET support = :s, coverage = :c, needs_review = :r WHERE id = :id")
                .param("s", support).param("c", coverage).param("r", needsReview).param("id", digestId).update();
    }
}
