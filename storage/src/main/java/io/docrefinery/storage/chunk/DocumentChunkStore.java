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
    /** 批次寫入用。 */
    private final org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate named;
    private final JsonMapper json = JsonMapper.builder().build();

    public DocumentChunkStore(JdbcClient jdbc,
                              org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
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
        // 批次寫入（每批 500 筆），大型文件的上千個切塊不必逐筆往返
        io.docrefinery.storage.BatchWriter.run(named, """
                INSERT INTO document_chunk (id, tenant_id, document_id, ordinal, kind, content, heading_path,
                    page_from, page_to, block_ids, embedding, embedding_model, created_at)
                VALUES (:id, :tenant, :doc, :ordinal, :kind, :content, CAST(:heading AS jsonb),
                    :pageFrom, :pageTo, CAST(:blocks AS jsonb), CAST(:embedding AS vector), :model, :now)
                """, rows.stream().map(r -> new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("tenant", tenantId)
                .addValue("doc", parsedDocumentId)
                .addValue("ordinal", r.ordinal())
                .addValue("kind", r.kind())
                .addValue("content", r.content())
                .addValue("heading", json.writeValueAsString(r.headingPath()))
                .addValue("pageFrom", r.pageFrom())
                .addValue("pageTo", r.pageTo())
                .addValue("blocks", json.writeValueAsString(r.blockIds()))
                .addValue("embedding", vectorLiteral(r.embedding()))
                .addValue("model", embeddingModel)
                .addValue("now", Timestamp.from(now)))
                .toArray(org.springframework.jdbc.core.namedparam.MapSqlParameterSource[]::new));
        jdbc.sql("""
                UPDATE parsed_document SET index_status = 'INDEXED', index_error = NULL, indexed_at = :now,
                    digest_status = 'PENDING', digest_error = NULL
                WHERE id = :doc
                """).param("now", Timestamp.from(now)).param("doc", parsedDocumentId).update();
        // 切塊 id 換了：章節與文件摘要引用舊切塊，刪除後重新排入摘要（同一交易）
        jdbc.sql("DELETE FROM chunk_digest WHERE document_id = ?").param(parsedDocumentId).update();
        // 切塊 id 換了，舊的議題歸類已隨 FK 連帶刪除；共用這份解析結果的文件重新排入歸類
        jdbc.sql("""
                UPDATE document SET classify_status = 'PENDING', classify_error = NULL,
                    summary_status = 'PENDING', summary_error = NULL
                WHERE task_id IN (SELECT id FROM parse_task WHERE document_id = ?)
                """).param(parsedDocumentId).update();
        // 摘要引用的切塊已換掉：刪除共用這份解析結果的文件的摘要
        jdbc.sql("""
                DELETE FROM topic_summary WHERE document_id IN (
                    SELECT d.id FROM document d JOIN parse_task t ON t.id = d.task_id WHERE t.document_id = ?)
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

    /** 切塊明細（管理介面瀏覽用）。 */
    public record ChunkDetail(UUID id, int ordinal, String kind, String content, List<String> headingPath, int pageFrom,
                              int pageTo, List<String> blockIds) {
    }

    /** 解析結果的切塊明細（不含向量），依序號排序。 */
    public List<ChunkDetail> listChunkDetails(UUID parsedDocumentId) {
        return jdbc.sql("""
                SELECT id, ordinal, kind, content, heading_path, page_from, page_to, block_ids FROM document_chunk
                WHERE document_id = ? ORDER BY ordinal
                """).param(parsedDocumentId)
                .query((rs, n) -> new ChunkDetail(rs.getObject("id", UUID.class), rs.getInt("ordinal"),
                        rs.getString("kind"), rs.getString("content"),
                        json.readValue(rs.getString("heading_path"), STRING_LIST), rs.getInt("page_from"),
                        rs.getInt("page_to"), json.readValue(rs.getString("block_ids"), STRING_LIST)))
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

    /**
     * 切塊經「文件 → 解析任務 → 解析結果」對到文件（一律經 document，沒有文件指向的舊解析不會被搜到），
     * 並依範圍加上專案、議題條件。同一切塊被多份文件共用時會出現多列，由呼叫端依切塊 id 去重。
     */
    private static final String SCOPED_FROM = """
            FROM document_chunk c
            JOIN parse_task t ON t.document_id = c.document_id
            JOIN document d ON d.task_id = t.id
            WHERE c.tenant_id = :tenant AND d.tenant_id = :tenant
            """;

    /** 依範圍組出額外的 WHERE 條件。 */
    private static String scopeFilter(SearchScope scope) {
        StringBuilder sb = new StringBuilder();
        if (scope.projectId() != null) {
            sb.append(" AND d.project_id = :project");
        }
        if (scope.topics() != null && !scope.topics().isEmpty()) {
            sb.append(" AND EXISTS (SELECT 1 FROM chunk_topic ct WHERE ct.chunk_id = c.id AND ct.document_id = d.id")
                    .append(" AND ct.topic IN (:topics))");
        }
        return sb.toString();
    }

    private static JdbcClient.StatementSpec bindScope(JdbcClient.StatementSpec spec, SearchScope scope) {
        spec = spec.param("tenant", scope.tenantId());
        if (scope.projectId() != null) {
            spec = spec.param("project", scope.projectId());
        }
        if (scope.topics() != null && !scope.topics().isEmpty()) {
            spec = spec.param("topics", scope.topics());
        }
        return spec;
    }

    /**
     * 向量軌道：範圍內餘弦距離最近的 k 筆。
     * pgvector 0.8 起的 iterative scan：HNSW 先取 ef_search 個候選再套 WHERE，範圍條件嚴格時候選可能全被濾掉；
     * 開 relaxed_order 讓索引持續掃描直到湊滿，外層再依距離排序。SET LOCAL 只在交易內有效，所以本方法要開交易。
     */
    @Transactional(readOnly = true)
    public List<ChunkHit> searchVector(SearchScope scope, float[] query, int k) {
        jdbc.sql("SET LOCAL hnsw.iterative_scan = relaxed_order").update();
        jdbc.sql("SET LOCAL hnsw.ef_search = " + Math.max(40, Math.min(1000, k * 2))).update();
        String sql = "SELECT * FROM (SELECT c.*, d.id AS doc_id, d.project_id AS doc_project, d.source_name AS doc_name,"
                + " c.embedding <=> CAST(:q AS vector) AS dist " + SCOPED_FROM + scopeFilter(scope)
                + " ORDER BY c.embedding <=> CAST(:q AS vector) LIMIT :k) r ORDER BY r.dist";
        return bindScope(jdbc.sql(sql), scope).param("q", vectorLiteral(query)).param("k", k)
                .query((rs, n) -> hit(rs, 1 - rs.getDouble("dist"))).list();
    }

    /** 關鍵字軌道：範圍內內容包含查詢字串（不分大小寫，萬用字元已跳脫），依 trigram 相似度排序。 */
    public List<ChunkHit> searchKeyword(SearchScope scope, String keyword, int k) {
        String pattern = "%" + keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        String sql = "SELECT c.*, d.id AS doc_id, d.project_id AS doc_project, d.source_name AS doc_name,"
                + " similarity(c.content, :kw) AS score " + SCOPED_FROM + scopeFilter(scope)
                + " AND c.content ILIKE :pattern ORDER BY score DESC, c.document_id, c.ordinal LIMIT :k";
        return bindScope(jdbc.sql(sql), scope).param("kw", keyword).param("pattern", pattern).param("k", k)
                .query((rs, n) -> hit(rs, rs.getDouble("score"))).list();
    }

    private ChunkHit hit(ResultSet rs, double score) throws SQLException {
        return new ChunkHit(rs.getObject("id", UUID.class), rs.getObject("document_id", UUID.class),
                rs.getString("doc_name"), rs.getInt("ordinal"), rs.getString("kind"), rs.getString("content"),
                json.readValue(rs.getString("heading_path"), STRING_LIST), rs.getInt("page_from"),
                rs.getInt("page_to"), json.readValue(rs.getString("block_ids"), STRING_LIST), score,
                rs.getObject("doc_id", UUID.class), rs.getObject("doc_project", UUID.class));
    }

    /** pgvector 文字格式：[0.1,0.2,...]。 */
    static String vectorLiteral(float[] v) {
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
