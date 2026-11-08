package io.docrefinery.storage.batch;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 批次任務（batch_job）：建立、列出、依各文件階段狀態推導進度、彙總 AI 成本，以及重新摘要的重設。
 */
@Component
public class BatchJobStore {

    /** 重新摘要。 */
    public static final String REDIGEST = "REDIGEST";
    /** 重新對齊。 */
    public static final String REALIGN = "REALIGN";

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    /** 批次。 */
    public record BatchRow(UUID id, UUID projectId, String kind, String stage, String label, List<UUID> documentIds,
                           int skipped, String createdBy, Instant createdAt, Instant finishedAt) {
    }

    /**
     * 批次中一份文件的狀態。
     *
     * @param status DONE／FAILED／RUNNING／WAITING
     * @param counts 階段成果（摘要：sections、rewritten、review；對齊：factsWithDimensions）
     */
    public record Item(UUID documentId, String sourceName, String status, String error, Map<String, Long> counts) {
    }

    /** 一個供應商的呼叫彙總。 */
    public record Cost(String provider, long calls, long promptTokens, long completionTokens, long cachedTokens) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json = JsonMapper.builder().build();

    public BatchJobStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 建立批次，回傳 id。 */
    public UUID create(UUID projectId, String kind, String stage, String label, List<UUID> documentIds, int skipped,
            String actor, Instant now) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO batch_job (id, project_id, kind, stage, label, document_ids, skipped, created_by, created_at)
                VALUES (:id, :project, :kind, :stage, :label, CAST(:docs AS jsonb), :skipped, :actor, :now)
                """).param("id", id).param("project", projectId).param("kind", kind).param("stage", stage)
                .param("label", label)
                .param("docs", json.writeValueAsString(documentIds.stream().map(UUID::toString).toList()))
                .param("skipped", skipped).param("actor", actor).param("now", Timestamp.from(now)).update();
        return id;
    }

    /** 專案的批次（新到舊）。 */
    public List<BatchRow> list(UUID projectId, int limit) {
        return jdbc.sql("SELECT * FROM batch_job WHERE project_id = ? ORDER BY created_at DESC LIMIT ?")
                .param(projectId).param(limit).query((rs, n) -> map(rs)).list();
    }

    public Optional<BatchRow> get(UUID id) {
        return jdbc.sql("SELECT * FROM batch_job WHERE id = ?").param(id).query((rs, n) -> map(rs)).optional();
    }

    /** 全部結束時寫入結束時間（只寫一次）。 */
    public void markFinished(UUID id, Instant now) {
        jdbc.sql("UPDATE batch_job SET finished_at = :now WHERE id = :id AND finished_at IS NULL")
                .param("now", Timestamp.from(now)).param("id", id).update();
    }

    /** 各文件在批次階段的狀態與成果。 */
    public List<Item> items(BatchRow b) {
        if (b.documentIds().isEmpty()) {
            return List.of();
        }
        String sql = switch (b.stage()) {
            case "digest" -> """
                    SELECT d.id, d.source_name, p.digest_status AS raw, p.digest_error AS error,
                        (SELECT count(*) FROM chunk_digest g WHERE g.document_id = p.id AND g.level = 'SECTION') AS sections,
                        (SELECT count(*) FROM chunk_digest g WHERE g.document_id = p.id AND g.rewritten) AS rewritten,
                        (SELECT count(*) FROM chunk_digest g WHERE g.document_id = p.id AND g.needs_review) AS review
                    FROM document d JOIN parse_task t ON t.id = d.task_id
                    LEFT JOIN parsed_document p ON p.id = t.document_id
                    WHERE d.id IN (:ids)
                    """;
            case "align" -> """
                    SELECT d.id, d.source_name, d.align_status AS raw, d.align_error AS error,
                        (SELECT count(*) FROM table_fact f WHERE f.document_id = d.id AND f.dimensions <> '{}')
                            AS facts_with_dimensions
                    FROM document d WHERE d.id IN (:ids)
                    """;
            default -> throw new IllegalArgumentException("不支援的批次階段：" + b.stage());
        };
        Map<UUID, Item> byId = new LinkedHashMap<>();
        jdbc.sql(sql).param("ids", b.documentIds()).query((rs, n) -> item(rs, b.stage())).list()
                .forEach(i -> byId.put(i.documentId(), i));
        // 依批次建立時的順序
        List<Item> out = new ArrayList<>();
        b.documentIds().forEach(id -> {
            Item i = byId.get(id);
            if (i != null) {
                out.add(i);
            }
        });
        return out;
    }

    /**
     * 批次期間這些文件的 AI 呼叫彙總（依階段的用途過濾，避免混入同時在跑的其他階段）。
     * 摘要階段的呼叫掛在解析結果（parsed:），其他掛在文件（document:）。
     */
    public List<Cost> cost(BatchRow b) {
        if (b.documentIds().isEmpty()) {
            return List.of();
        }
        String purpose = switch (b.stage()) {
            case "digest" -> "digest%";
            case "align" -> "categorize-table%";
            default -> "%";
        };
        return jdbc.sql("""
                SELECT provider, count(*) AS calls, coalesce(sum(prompt_tokens), 0) AS pt,
                    coalesce(sum(completion_tokens), 0) AS ct, coalesce(sum(cached_tokens), 0) AS cached
                FROM ai_call_log
                WHERE created_at >= :start AND purpose LIKE :purpose AND status = 'SUCCESS'
                  AND correlation_id IN (
                      SELECT 'document:' || d.id FROM document d WHERE d.id IN (:ids)
                      UNION SELECT 'parsed:' || t.document_id FROM document d JOIN parse_task t ON t.id = d.task_id
                      WHERE d.id IN (:ids) AND t.document_id IS NOT NULL)
                GROUP BY provider ORDER BY provider
                """).param("start", Timestamp.from(b.createdAt())).param("purpose", purpose)
                .param("ids", b.documentIds())
                .query((rs, n) -> new Cost(rs.getString("provider"), rs.getLong("calls"), rs.getLong("pt"),
                        rs.getLong("ct"), rs.getLong("cached")))
                .list();
    }

    /**
     * 重新摘要：把文件對應的解析結果改回 PENDING（略過正在摘要中的，避免進行中的結果與新一輪互相覆蓋）。
     *
     * @return 實際重設的文件與略過的文件
     */
    @Transactional
    public Reset resetDigest(List<UUID> documentIds) {
        if (documentIds.isEmpty()) {
            return new Reset(List.of(), List.of());
        }
        List<UUID> parsed = jdbc.sql("""
                UPDATE parsed_document SET digest_status = 'PENDING', digest_error = NULL
                WHERE index_status = 'INDEXED' AND digest_status <> 'DIGESTING' AND id IN (
                    SELECT t.document_id FROM document d JOIN parse_task t ON t.id = d.task_id WHERE d.id IN (:ids))
                RETURNING id
                """).param("ids", documentIds).query(UUID.class).list();
        List<UUID> reset = parsed.isEmpty() ? List.of() : jdbc.sql("""
                SELECT d.id FROM document d JOIN parse_task t ON t.id = d.task_id
                WHERE d.id IN (:ids) AND t.document_id IN (:parsed)
                """).param("ids", documentIds).param("parsed", parsed).query(UUID.class).list();
        List<UUID> skipped = documentIds.stream().filter(id -> !reset.contains(id)).toList();
        return new Reset(reset, skipped);
    }

    /** 重設結果。 */
    public record Reset(List<UUID> reset, List<UUID> skipped) {
    }

    /** 專案中含待審章節或文件摘要的文件。 */
    public List<UUID> documentsWithDigestReview(UUID projectId) {
        return jdbc.sql("""
                SELECT d.id FROM document d JOIN parse_task t ON t.id = d.task_id
                WHERE d.project_id = ? AND EXISTS (
                    SELECT 1 FROM chunk_digest g WHERE g.document_id = t.document_id AND g.needs_review)
                ORDER BY d.created_at
                """).param(projectId).query(UUID.class).list();
    }

    /** 專案中已建完索引的文件。 */
    public List<UUID> indexedDocuments(UUID projectId) {
        return jdbc.sql("""
                SELECT d.id FROM document d JOIN parse_task t ON t.id = d.task_id
                JOIN parsed_document p ON p.id = t.document_id
                WHERE d.project_id = ? AND p.index_status = 'INDEXED' ORDER BY d.created_at
                """).param(projectId).query(UUID.class).list();
    }

    private Item item(ResultSet rs, String stage) throws SQLException {
        String raw = rs.getString("raw");
        String status = switch (stage) {
            case "digest" -> status(raw, "DIGESTING", "DIGESTED");
            default -> status(raw, "ALIGNING", "ALIGNED");
        };
        Map<String, Long> counts = new LinkedHashMap<>();
        if ("digest".equals(stage)) {
            counts.put("sections", rs.getLong("sections"));
            counts.put("rewritten", rs.getLong("rewritten"));
            counts.put("review", rs.getLong("review"));
        } else {
            counts.put("factsWithDimensions", rs.getLong("facts_with_dimensions"));
        }
        return new Item(rs.getObject("id", UUID.class), rs.getString("source_name"), status, rs.getString("error"),
                counts);
    }

    private static String status(String raw, String running, String done) {
        if (raw == null || "PENDING".equals(raw)) {
            return "WAITING";
        }
        if (raw.equals(running)) {
            return "RUNNING";
        }
        if (raw.equals(done)) {
            return "DONE";
        }
        return "FAILED".equals(raw) ? "FAILED" : "WAITING";
    }

    private BatchRow map(ResultSet rs) throws SQLException {
        Timestamp fin = rs.getTimestamp("finished_at");
        return new BatchRow(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
                rs.getString("kind"), rs.getString("stage"), rs.getString("label"),
                json.readValue(rs.getString("document_ids"), STRING_LIST).stream().map(UUID::fromString).toList(),
                rs.getInt("skipped"), rs.getString("created_by"), rs.getTimestamp("created_at").toInstant(),
                fin == null ? null : fin.toInstant());
    }
}
