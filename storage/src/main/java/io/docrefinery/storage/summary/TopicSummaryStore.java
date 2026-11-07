package io.docrefinery.storage.summary;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 報告×議題摘要的存取（topic_summary 與 document 的摘要狀態）。
 * 摘要的重設由歸類與索引的寫入端連動處理：ChunkTopicStore（歸類完成、人工改判、議題變更）與
 * DocumentChunkStore（重建索引）在同一交易內把摘要狀態改回 PENDING，議題變更與重建索引另刪除既有摘要。
 */
@Component
public class TopicSummaryStore {

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final JsonMapper json = JsonMapper.builder().build();

    public TopicSummaryStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 領取一份待摘要文件（歸類已完成；PENDING 或 SUMMARIZING 租約過期），改為 SUMMARIZING。 */
    @Transactional
    public Optional<UUID> claimPending(Instant now, Duration lease) {
        return jdbc.sql("""
                UPDATE document SET summary_status = 'SUMMARIZING', summary_started_at = :now, summary_error = NULL
                WHERE id = (
                    SELECT d.id FROM document d
                    WHERE d.classify_status = 'CLASSIFIED'
                      AND (d.summary_status = 'PENDING'
                           OR (d.summary_status = 'SUMMARIZING' AND d.summary_started_at < :expired))
                    ORDER BY d.created_at
                    LIMIT 1
                    FOR UPDATE OF d SKIP LOCKED)
                RETURNING id
                """)
                .param("now", Timestamp.from(now))
                .param("expired", Timestamp.from(now.minus(lease)))
                .query(UUID.class).optional();
    }

    /** 摘要輸入：依歸類當下記錄的待審狀態。 */
    public List<SummaryInput> inputs(UUID documentId) {
        return inputs(documentId, null);
    }

    /**
     * 摘要輸入：文件已歸類到議題（不含「其他」）的切塊，依議題、切塊順序。
     *
     * @param threshold 待審門檻（查詢時判斷：未覆核且信心低於門檻）；null 用歸類當下記錄的狀態
     */
    public List<SummaryInput> inputs(UUID documentId, Double threshold) {
        String review = threshold == null ? "ct.needs_review"
                : "(ct.reviewed_at IS NULL AND ct.confidence < " + threshold + ")";
        return jdbc.sql("""
                SELECT ct.topic, c.id, c.ordinal, c.page_from, c.heading_path, c.content, %s AS needs_review
                FROM chunk_topic ct JOIN document_chunk c ON c.id = ct.chunk_id
                WHERE ct.document_id = ? AND ct.topic <> '其他'
                ORDER BY ct.topic, c.ordinal
                """.formatted(review)).param(documentId)
                .query((rs, n) -> new SummaryInput(rs.getString("topic"), rs.getObject("id", UUID.class),
                        rs.getInt("ordinal"), rs.getInt("page_from"),
                        json.readValue(rs.getString("heading_path"), STRING_LIST), rs.getString("content"),
                        rs.getBoolean("needs_review")))
                .list();
    }

    /** 文件所屬專案（取專案層級的設定）。 */
    public Optional<UUID> projectOf(UUID documentId) {
        return jdbc.sql("SELECT project_id FROM document WHERE id = ?").param(documentId).query(UUID.class).optional();
    }

    /** 既有摘要的輸入指紋（議題 → 指紋）。 */
    public Map<String, String> fingerprints(UUID documentId) {
        Map<String, String> m = new HashMap<>();
        jdbc.sql("SELECT topic, fingerprint FROM topic_summary WHERE document_id = ?").param(documentId)
                .query((rs, n) -> m.put(rs.getString("topic"), rs.getString("fingerprint"))).list();
        return m;
    }

    /**
     * 寫入結果並標記 SUMMARIZED：upserts 覆寫或新增，不在 keepTopics 的議題刪除（議題已沒有切塊）。
     * 先鎖文件列確認仍是 SUMMARIZING：途中被重設（改判、議題變更、重建索引）時捨棄，文件留在 PENDING。
     *
     * @return 是否寫入
     */
    @Transactional
    public boolean apply(UUID documentId, List<TopicSummaryRow> upserts, Set<String> keepTopics, Instant now) {
        String status = jdbc.sql("SELECT summary_status FROM document WHERE id = ? FOR UPDATE").param(documentId)
                .query(String.class).optional().orElse(null);
        if (!"SUMMARIZING".equals(status)) {
            return false;
        }
        if (keepTopics.isEmpty()) {
            jdbc.sql("DELETE FROM topic_summary WHERE document_id = ?").param(documentId).update();
        } else {
            jdbc.sql("DELETE FROM topic_summary WHERE document_id = :doc AND topic NOT IN (:keep)")
                    .param("doc", documentId).param("keep", keepTopics).update();
        }
        for (TopicSummaryRow r : upserts) {
            jdbc.sql("""
                    INSERT INTO topic_summary (id, document_id, topic, points, chunk_ids, fingerprint,
                        excluded_pending_review, model, created_at)
                    VALUES (:id, :doc, :topic, CAST(:points AS jsonb), CAST(:chunks AS jsonb), :fp, :excluded, :model, :now)
                    ON CONFLICT (document_id, topic) DO UPDATE SET points = EXCLUDED.points,
                        chunk_ids = EXCLUDED.chunk_ids, fingerprint = EXCLUDED.fingerprint,
                        excluded_pending_review = EXCLUDED.excluded_pending_review, model = EXCLUDED.model,
                        created_at = EXCLUDED.created_at
                    """)
                    .param("id", UUID.randomUUID()).param("doc", documentId).param("topic", r.topic())
                    .param("points", r.pointsJson())
                    .param("chunks", json.writeValueAsString(r.chunkIds().stream().map(UUID::toString).toList()))
                    .param("fp", r.fingerprint()).param("excluded", r.excludedPendingReview())
                    .param("model", r.model()).param("now", Timestamp.from(now))
                    .update();
        }
        jdbc.sql("UPDATE document SET summary_status = 'SUMMARIZED', summary_error = NULL WHERE id = ?")
                .param(documentId).update();
        return true;
    }

    /** 標記摘要失敗（改回 PENDING 即重跑）。 */
    public void markFailed(UUID documentId, String error) {
        jdbc.sql("UPDATE document SET summary_status = 'FAILED', summary_error = :error WHERE id = :id")
                .param("error", error).param("id", documentId).update();
    }

    public Optional<String> summaryStatus(UUID documentId) {
        return jdbc.sql("SELECT summary_status FROM document WHERE id = ?").param(documentId)
                .query(String.class).optional();
    }

    /** 文件的各議題摘要，依議題名稱。 */
    public List<TopicSummaryView> forDocument(UUID documentId) {
        return jdbc.sql(SELECT_VIEW + " WHERE s.document_id = ? ORDER BY s.topic").param(documentId)
                .query(this::view).list();
    }

    /** 專案內某議題的跨文件摘要，依文件建立時間（之後跨縣市比較用）。 */
    public List<TopicSummaryView> forProjectTopic(UUID projectId, String topic) {
        return jdbc.sql(SELECT_VIEW + " WHERE d.project_id = :p AND s.topic = :t ORDER BY d.created_at")
                .param("p", projectId).param("t", topic).query(this::view).list();
    }

    private static final String SELECT_VIEW = """
            SELECT s.document_id, d.source_name, s.topic, s.points, s.excluded_pending_review, s.model, s.created_at
            FROM topic_summary s JOIN document d ON d.id = s.document_id
            """;

    private TopicSummaryView view(ResultSet rs, int n) throws SQLException {
        return new TopicSummaryView(rs.getObject("document_id", UUID.class), rs.getString("source_name"),
                rs.getString("topic"), rs.getString("points"), rs.getInt("excluded_pending_review"),
                rs.getString("model"), rs.getTimestamp("created_at").toInstant());
    }
}
