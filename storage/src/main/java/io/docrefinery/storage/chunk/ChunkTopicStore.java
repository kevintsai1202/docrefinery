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
 * 切塊議題歸類的存取（chunk_topic 與 document 的歸類狀態）。JdbcClient 實作，與 {@link DocumentChunkStore} 同一作法。
 */
@Component
public class ChunkTopicStore {

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    /** 批次寫入用。 */
    private final org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate named;
    private final JsonMapper json = JsonMapper.builder().build();

    public ChunkTopicStore(JdbcClient jdbc, org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    /**
     * 領取一份待歸類文件（PENDING，或 CLASSIFYING 但租約過期），改為 CLASSIFYING。
     * 只領「專案有議題、解析結果已建索引」的文件。FOR UPDATE OF d 只鎖 document，不與建索引 worker 搶 parsed_document。
     */
    @Transactional
    public Optional<ClassifyClaim> claimPending(Instant now, Duration lease) {
        Optional<UUID> id = jdbc.sql("""
                UPDATE document SET classify_status = 'CLASSIFYING', classify_started_at = :now, classify_error = NULL
                WHERE id = (
                    SELECT d.id FROM document d
                    JOIN parse_task t ON t.id = d.task_id
                    JOIN parsed_document p ON p.id = t.document_id
                    WHERE (d.classify_status = 'PENDING'
                           OR (d.classify_status = 'CLASSIFYING' AND d.classify_started_at < :expired))
                      AND p.index_status = 'INDEXED'
                      AND EXISTS (SELECT 1 FROM project_topic pt WHERE pt.project_id = d.project_id)
                    ORDER BY d.created_at
                    LIMIT 1
                    FOR UPDATE OF d SKIP LOCKED)
                RETURNING id
                """)
                .param("now", Timestamp.from(now))
                .param("expired", Timestamp.from(now.minus(lease)))
                .query(UUID.class).optional();
        return id.map(docId -> jdbc.sql("""
                SELECT d.id, d.project_id, t.document_id AS parsed_id
                FROM document d JOIN parse_task t ON t.id = d.task_id WHERE d.id = ?
                """).param(docId).query((rs, n) -> new ClassifyClaim(rs.getObject("id", UUID.class),
                rs.getObject("project_id", UUID.class), rs.getObject("parsed_id", UUID.class))).single());
    }

    /**
     * 整批取代文件的歸類結果並標記 CLASSIFIED（同一交易）。
     * 先鎖文件列並確認仍是 CLASSIFYING：歸類途中議題被改（resetProject 已改回 PENDING）時，舊結果直接捨棄，
     * 文件留在 PENDING 等下一輪以新議題重跑。
     *
     * @return 是否寫入（false 表示結果已過期而捨棄）
     */
    @Transactional
    public boolean replace(UUID documentId, List<ChunkTopicRow> rows, Instant now) {
        String status = jdbc.sql("SELECT classify_status FROM document WHERE id = ? FOR UPDATE").param(documentId)
                .query(String.class).optional().orElse(null);
        if (!"CLASSIFYING".equals(status)) {
            return false;
        }
        jdbc.sql("DELETE FROM chunk_topic WHERE document_id = ?").param(documentId).update();
        io.docrefinery.storage.BatchWriter.run(named, """
                INSERT INTO chunk_topic (id, document_id, chunk_id, topic, ai_topic, confidence, probabilities,
                    needs_review, created_at)
                VALUES (:id, :doc, :chunk, :topic, :topic, :confidence, CAST(:probs AS jsonb), :review, :now)
                """, rows.stream().map(r -> new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("doc", documentId)
                .addValue("chunk", r.chunkId())
                .addValue("topic", r.topic())
                .addValue("confidence", r.confidence())
                .addValue("probs", json.writeValueAsString(r.probabilities()))
                .addValue("review", r.needsReview())
                .addValue("now", Timestamp.from(now)))
                .toArray(org.springframework.jdbc.core.namedparam.MapSqlParameterSource[]::new));
        jdbc.sql("UPDATE document SET classify_status = 'CLASSIFIED', classify_error = NULL,"
                + " summary_status = 'PENDING', summary_error = NULL WHERE id = ?").param(documentId).update();
        return true;
    }

    /**
     * 人工改判（或確認）一個切塊的議題：議題改為人工指定、不再待審、記錄覆核者與時間；AI 原判保留在 ai_topic。
     *
     * @param topic    議題名稱或「其他」（呼叫端須先確認是專案議題）
     * @param reviewer 覆核者（目前無登入，由前端填寫）
     * @return 該文件有這個切塊的歸類結果才為 true
     */
    @Transactional
    public boolean review(UUID documentId, UUID chunkId, String topic, String reviewer, Instant now) {
        jdbc.sql("UPDATE document SET summary_status = 'PENDING', summary_error = NULL WHERE id = ?")
                .param(documentId).update();
        return jdbc.sql("""
                UPDATE chunk_topic SET topic = :topic, needs_review = FALSE, reviewed_by = :reviewer, reviewed_at = :now
                WHERE document_id = :doc AND chunk_id = :chunk
                """)
                .param("topic", topic).param("reviewer", reviewer).param("now", Timestamp.from(now))
                .param("doc", documentId).param("chunk", chunkId).update() == 1;
    }

    /** 標記歸類失敗（不自動重試；改回 PENDING 即重跑）。 */
    public void markFailed(UUID documentId, String error) {
        jdbc.sql("UPDATE document SET classify_status = 'FAILED', classify_error = :error WHERE id = :id")
                .param("error", error).param("id", documentId).update();
    }

    /** 專案議題改變：專案內文件的歸類結果清除，重新排入歸類。 */
    @Transactional
    public void resetProject(UUID projectId) {
        jdbc.sql("DELETE FROM topic_summary WHERE document_id IN (SELECT id FROM document WHERE project_id = ?)")
                .param(projectId).update();
        jdbc.sql("DELETE FROM chunk_topic WHERE document_id IN (SELECT id FROM document WHERE project_id = ?)")
                .param(projectId).update();
        jdbc.sql("UPDATE document SET classify_status = 'PENDING', classify_error = NULL,"
                + " summary_status = 'PENDING', summary_error = NULL WHERE project_id = ?")
                .param(projectId).update();
    }

    public Optional<String> classifyStatus(UUID documentId) {
        return jdbc.sql("SELECT classify_status FROM document WHERE id = ?").param(documentId)
                .query(String.class).optional();
    }

    /** 文件的歸類結果，依切塊順序。 */
    public List<ChunkTopicView> forDocument(UUID documentId) {
        return jdbc.sql(SELECT_VIEW + " WHERE ct.document_id = ? ORDER BY c.ordinal").param(documentId)
                .query(this::view).list();
    }

    /**
     * 待審條件（查詢時判斷）：尚未人工覆核，且歸到「其他」或信心低於門檻。
     * 門檻在設定頁調整後立即生效，不必重新歸類；needs_review 欄位只記歸類當下的判斷。
     */
    private static final String NEEDS_REVIEW = "(ct.reviewed_at IS NULL AND (ct.topic = '其他' OR ct.confidence < :th))";

    /** 文件的歸類結果（待審依 threshold 判斷），依切塊順序。 */
    public List<ChunkTopicView> forDocument(UUID documentId, double threshold) {
        return jdbc.sql(selectView(NEEDS_REVIEW) + " WHERE ct.document_id = :doc ORDER BY c.ordinal")
                .param("doc", documentId).param("th", threshold).query(this::view).list();
    }

    /** 專案內待覆核的切塊（依 threshold 判斷），依文件建立時間、切塊順序。 */
    public List<ChunkTopicView> reviewForProject(UUID projectId, double threshold) {
        return jdbc.sql(selectView(NEEDS_REVIEW) + " WHERE d.project_id = :p AND " + NEEDS_REVIEW
                + " ORDER BY d.created_at, c.ordinal").param("p", projectId).param("th", threshold)
                .query(this::view).list();
    }

    /** 專案內待覆核的切塊（依歸類當下記錄的 needs_review），依文件建立時間、切塊順序。 */
    public List<ChunkTopicView> reviewForProject(UUID projectId) {
        return jdbc.sql(SELECT_VIEW + " WHERE d.project_id = ? AND ct.needs_review ORDER BY d.created_at, c.ordinal")
                .param(projectId).query(this::view).list();
    }

    private static String selectView(String needsReviewExpr) {
        return SELECT_VIEW.replace("ct.needs_review,", needsReviewExpr + " AS needs_review,");
    }

    private static final String SELECT_VIEW = """
            SELECT d.id AS document_id, d.source_name, c.id AS chunk_id, c.ordinal, c.kind, c.page_from,
                   c.heading_path, c.content, ct.topic, ct.ai_topic, ct.confidence, ct.needs_review,
                   ct.reviewed_by, ct.reviewed_at
            FROM chunk_topic ct
            JOIN document d ON d.id = ct.document_id
            JOIN document_chunk c ON c.id = ct.chunk_id
            """;

    private ChunkTopicView view(ResultSet rs, int rowNum) throws SQLException {
        return new ChunkTopicView(rs.getObject("document_id", UUID.class), rs.getString("source_name"),
                rs.getObject("chunk_id", UUID.class), rs.getInt("ordinal"), rs.getString("kind"),
                rs.getInt("page_from"), json.readValue(rs.getString("heading_path"), STRING_LIST),
                rs.getString("content"), rs.getString("topic"), rs.getString("ai_topic"), rs.getDouble("confidence"),
                rs.getBoolean("needs_review"), rs.getString("reviewed_by"),
                rs.getTimestamp("reviewed_at") == null ? null : rs.getTimestamp("reviewed_at").toInstant());
    }
}
