package io.docrefinery.storage.chunk;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 切塊與向量的存取（document_chunk 與 parsed_document 的索引狀態）。
 * 標 @Component 而非 @Repository：JdbcClient 已拋出 DataAccessException，不需例外轉譯（轉譯會把參數檢查的 IllegalArgumentException 包掉）。
 * 用 JdbcClient 而非 JPA：vector 欄位不必引入 hibernate-vector，Hibernate validate 也只檢查有對應的實體。
 */
@Component
public class DocumentChunkStore {

    /** 向量維度，與 V4 的 vector(1024) 一致。 */
    public static final int DIMENSIONS = 1024;

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final JsonMapper json = JsonMapper.builder().build();

    public DocumentChunkStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 領取一份待建索引的文件（PENDING，或 INDEXING 但租約已過期），改為 INDEXING。
     * SKIP LOCKED 讓多個 worker 不會領到同一份。
     */
    @Transactional
    public Optional<UUID> claimPending(Instant now, Duration lease) {
        return jdbc.sql("""
                UPDATE parsed_document SET index_status = 'INDEXING', index_started_at = :now, index_error = NULL
                WHERE id = (
                    SELECT id FROM parsed_document
                    WHERE index_status = 'PENDING'
                       OR (index_status = 'INDEXING' AND index_started_at < :expired)
                    ORDER BY created_at
                    LIMIT 1
                    FOR UPDATE SKIP LOCKED)
                RETURNING id
                """)
                .param("now", Timestamp.from(now))
                .param("expired", Timestamp.from(now.minus(lease)))
                .query(UUID.class).optional();
    }

    /**
     * 整批取代某文件的切塊並標記 INDEXED（同一交易）。重跑不會產生重複切塊。
     *
     * @throws IllegalArgumentException 向量維度不是 {@link #DIMENSIONS}
     */
    @Transactional
    public void replaceChunks(UUID parsedDocumentId, String tenantId, List<ChunkRow> rows, String embeddingModel,
            Instant now) {
        for (ChunkRow r : rows) {
            if (r.embedding() == null || r.embedding().length != DIMENSIONS) {
                throw new IllegalArgumentException("向量維度須為 " + DIMENSIONS + "：切塊 " + r.ordinal() + " 為 "
                        + (r.embedding() == null ? "null" : r.embedding().length));
            }
        }
        jdbc.sql("DELETE FROM document_chunk WHERE document_id = ?").param(parsedDocumentId).update();
        for (ChunkRow r : rows) {
            jdbc.sql("""
                    INSERT INTO document_chunk (id, tenant_id, document_id, ordinal, kind, content, heading_path,
                        page_from, page_to, block_ids, embedding, embedding_model, created_at)
                    VALUES (:id, :tenant, :doc, :ordinal, :kind, :content, CAST(:heading AS jsonb),
                        :pageFrom, :pageTo, CAST(:blocks AS jsonb), CAST(:embedding AS vector), :model, :now)
                    """)
                    .param("id", UUID.randomUUID())
                    .param("tenant", tenantId)
                    .param("doc", parsedDocumentId)
                    .param("ordinal", r.ordinal())
                    .param("kind", r.kind())
                    .param("content", r.content())
                    .param("heading", json.writeValueAsString(r.headingPath()))
                    .param("pageFrom", r.pageFrom())
                    .param("pageTo", r.pageTo())
                    .param("blocks", json.writeValueAsString(r.blockIds()))
                    .param("embedding", vectorLiteral(r.embedding()))
                    .param("model", embeddingModel)
                    .param("now", Timestamp.from(now))
                    .update();
        }
        jdbc.sql("""
                UPDATE parsed_document SET index_status = 'INDEXED', index_error = NULL, indexed_at = :now
                WHERE id = :doc
                """).param("now", Timestamp.from(now)).param("doc", parsedDocumentId).update();
        // 切塊 id 換了，舊的議題歸類已隨 FK 連帶刪除；共用這份解析結果的文件重新排入歸類
        jdbc.sql("""
                UPDATE document SET classify_status = 'PENDING', classify_error = NULL
                WHERE task_id IN (SELECT id FROM parse_task WHERE document_id = ?)
                """).param(parsedDocumentId).update();
    }

    /** 解析結果的切塊（不含向量），依序號排序；議題歸類用。 */
    public List<StoredChunk> listChunks(UUID parsedDocumentId) {
        return jdbc.sql("""
                SELECT id, ordinal, kind, content, heading_path, page_from FROM document_chunk
                WHERE document_id = ? ORDER BY ordinal
                """).param(parsedDocumentId)
                .query((rs, n) -> new StoredChunk(rs.getObject("id", UUID.class), rs.getInt("ordinal"),
                        rs.getString("kind"), rs.getString("content"),
                        json.readValue(rs.getString("heading_path"), STRING_LIST), rs.getInt("page_from")))
                .list();
    }

    /** 標記建索引失敗（不自動重試；修正後可把狀態改回 PENDING 重跑）。 */
    public void markFailed(UUID parsedDocumentId, String error) {
        jdbc.sql("UPDATE parsed_document SET index_status = 'FAILED', index_error = :error WHERE id = :doc")
                .param("error", error).param("doc", parsedDocumentId).update();
    }

    /** 文件的索引狀態。 */
    public Optional<String> indexStatus(UUID parsedDocumentId) {
        return jdbc.sql("SELECT index_status FROM parsed_document WHERE id = ?").param(parsedDocumentId)
                .query(String.class).optional();
    }

    /** 向量軌道：餘弦距離最近的 k 筆。 */
    public List<ChunkHit> searchVector(String tenantId, float[] query, int k) {
        return jdbc.sql("""
                SELECT c.*, d.source_name, 1 - (c.embedding <=> CAST(:q AS vector)) AS score
                FROM document_chunk c JOIN parsed_document d ON d.id = c.document_id
                WHERE c.tenant_id = :tenant
                ORDER BY c.embedding <=> CAST(:q AS vector)
                LIMIT :k
                """)
                .param("q", vectorLiteral(query)).param("tenant", tenantId).param("k", k)
                .query(this::hit).list();
    }

    /** 關鍵字軌道：內容包含查詢字串（不分大小寫，萬用字元已跳脫），依 trigram 相似度排序。 */
    public List<ChunkHit> searchKeyword(String tenantId, String keyword, int k) {
        String pattern = "%" + keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return jdbc.sql("""
                SELECT c.*, d.source_name, similarity(c.content, :kw) AS score
                FROM document_chunk c JOIN parsed_document d ON d.id = c.document_id
                WHERE c.tenant_id = :tenant AND c.content ILIKE :pattern
                ORDER BY score DESC, c.document_id, c.ordinal
                LIMIT :k
                """)
                .param("kw", keyword).param("pattern", pattern).param("tenant", tenantId).param("k", k)
                .query(this::hit).list();
    }

    private ChunkHit hit(ResultSet rs, int rowNum) throws SQLException {
        return new ChunkHit(rs.getObject("id", UUID.class), rs.getObject("document_id", UUID.class),
                rs.getString("source_name"), rs.getInt("ordinal"), rs.getString("kind"), rs.getString("content"),
                json.readValue(rs.getString("heading_path"), STRING_LIST), rs.getInt("page_from"),
                rs.getInt("page_to"), json.readValue(rs.getString("block_ids"), STRING_LIST), rs.getDouble("score"));
    }

    /** pgvector 文字格式：[0.1,0.2,...]。 */
    private static String vectorLiteral(float[] v) {
        StringBuilder sb = new StringBuilder(v.length * 8).append('[');
        for (int i = 0; i < v.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(v[i]);
        }
        return sb.append(']').toString();
    }
}
