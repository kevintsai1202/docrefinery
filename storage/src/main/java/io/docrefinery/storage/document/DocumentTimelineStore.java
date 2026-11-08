package io.docrefinery.storage.document;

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

/**
 * 文件處理時間軸（P3-1）：把分散在六個地方的狀態（parse_task、parsed_document.index_status、
 * document 的歸類／摘要／表格／對齊狀態）彙整成一條依序的階段清單，每階段附成果數量與錯誤。
 * 一次 SQL 取齊，給 REST 與 SSE 推播共用。
 */
@Component
public class DocumentTimelineStore {

    /**
     * 一個處理階段。
     *
     * @param stage     代碼：upload、parse、index、classify、summary、table、align
     * @param label     顯示名稱
     * @param status    WAITING（尚未輪到）、QUEUED、RUNNING、DONE、FAILED、SKIPPED
     * @param rawStatus 原始狀態值（除錯用）
     * @param counts    成果數量（頁數、切塊、待審、表格、事實…）
     * @param startedAt 開始時間（可為 null）
     * @param error     錯誤訊息（可為 null）
     */
    public record Stage(String stage, String label, String status, String rawStatus, Map<String, Object> counts,
                        Instant startedAt, String error) {
    }

    private final JdbcClient jdbc;

    public DocumentTimelineStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 文件的處理時間軸；文件不存在為 empty。 */
    public Optional<List<Stage>> timeline(UUID documentId) {
        return jdbc.sql("""
                SELECT d.created_at, d.source_name,
                    EXISTS (SELECT 1 FROM project_topic pt WHERE pt.project_id = d.project_id) AS has_topics,
                    t.status AS parse_status, t.pages_done, t.total_pages, t.attempts, t.max_attempts, t.last_error,
                    t.updated_at AS parse_updated,
                    p.index_status, p.index_started_at, p.index_error,
                    (SELECT count(*) FROM document_chunk c WHERE c.document_id = p.id) AS chunks,
                    p.digest_status, p.digest_started_at, p.digest_error,
                    (SELECT count(*) FROM chunk_digest g WHERE g.document_id = p.id AND g.level = 'SECTION')
                        AS sections,
                    (SELECT count(*) FROM chunk_digest g WHERE g.document_id = p.id AND g.rewritten) AS rewritten,
                    (SELECT count(*) FROM chunk_digest g WHERE g.document_id = p.id AND g.needs_review) AS digest_review,
                    d.classify_status, d.classify_started_at, d.classify_error,
                    (SELECT count(*) FROM chunk_topic ct WHERE ct.document_id = d.id) AS classified,
                    (SELECT count(*) FROM chunk_topic ct WHERE ct.document_id = d.id AND ct.needs_review) AS review,
                    d.summary_status, d.summary_started_at, d.summary_error,
                    (SELECT count(*) FROM topic_summary s WHERE s.document_id = d.id) AS summaries,
                    d.table_status, d.table_started_at, d.table_error,
                    (SELECT count(*) FROM doc_table x WHERE x.document_id = d.id) AS tables,
                    (SELECT coalesce(sum(fact_count), 0) FROM doc_table x WHERE x.document_id = d.id) AS facts,
                    (SELECT coalesce(sum(invalid_count), 0) FROM doc_table x WHERE x.document_id = d.id) AS invalid,
                    (SELECT count(*) FROM doc_table x WHERE x.document_id = d.id AND x.needs_review) AS table_review,
                    (SELECT count(*) FROM doc_table x WHERE x.document_id = d.id AND x.summary IS NOT NULL
                        AND x.summary -> 'error' IS NULL) AS table_summaries,
                    d.align_status, d.align_started_at, d.align_error,
                    (SELECT count(*) FROM table_fact f WHERE f.document_id = d.id AND f.dimensions <> '{}') AS with_dims,
                    (SELECT count(*) FROM doc_table x WHERE x.document_id = d.id AND x.category_code IS NOT NULL)
                        AS categorized
                FROM document d
                JOIN parse_task t ON t.id = d.task_id
                LEFT JOIN parsed_document p ON p.id = t.document_id
                WHERE d.id = ?
                """).param(documentId).query(DocumentTimelineStore::map).optional();
    }

    private static List<Stage> map(ResultSet rs, int n) throws SQLException {
        List<Stage> out = new ArrayList<>();
        out.add(new Stage("upload", "上傳", "DONE", "DONE", counts("file", rs.getString("source_name")),
                ts(rs, "created_at"), null));

        String parse = rs.getString("parse_status");
        out.add(new Stage("parse", "解析", switch (parse) {
            case "QUEUED" -> "QUEUED";
            case "PARSING" -> "RUNNING";
            case "PARSED" -> "DONE";
            default -> "FAILED";
        }, parse, counts("pagesDone", rs.getInt("pages_done"), "totalPages", rs.getObject("total_pages"),
                "attempts", rs.getInt("attempts"), "maxAttempts", rs.getInt("max_attempts")),
                ts(rs, "parse_updated"), rs.getString("last_error")));
        boolean parsed = "PARSED".equals(parse);

        String index = rs.getString("index_status");
        out.add(new Stage("index", "切塊與向量索引", parsed ? status(index, "INDEXING", "INDEXED") : "WAITING", index,
                counts("chunks", rs.getLong("chunks")), ts(rs, "index_started_at"), rs.getString("index_error")));

        String digest = rs.getString("digest_status");
        out.add(new Stage("digest", "章節與文件摘要", "INDEXED".equals(index)
                ? status(digest, "DIGESTING", "DIGESTED") : "WAITING", digest, counts("sections", rs.getLong("sections"), "rewritten", rs.getLong("rewritten"), "review", rs.getLong("digest_review")),
                ts(rs, "digest_started_at"), rs.getString("digest_error")));

        String classify = rs.getString("classify_status");
        // 專案沒有議題：不做議題歸類與摘要
        boolean topics = rs.getBoolean("has_topics");
        out.add(new Stage("classify", "議題歸類", !topics ? "SKIPPED"
                : "INDEXED".equals(index) ? status(classify, "CLASSIFYING", "CLASSIFIED") : "WAITING", classify, counts("chunks", rs.getLong("classified"), "review", rs.getLong("review")),
                ts(rs, "classify_started_at"), rs.getString("classify_error")));

        String summary = rs.getString("summary_status");
        out.add(new Stage("summary", "報告×議題摘要", !topics ? "SKIPPED" : "CLASSIFIED".equals(classify)
                ? status(summary, "SUMMARIZING", "SUMMARIZED") : "WAITING", summary,
                counts("summaries", rs.getLong("summaries")), ts(rs, "summary_started_at"),
                rs.getString("summary_error")));

        String table = rs.getString("table_status");
        out.add(new Stage("table", "表格入庫", parsed ? status(table, "EXTRACTING", "EXTRACTED") : "WAITING", table,
                counts("tables", rs.getLong("tables"), "facts", rs.getLong("facts"), "invalid", rs.getLong("invalid"),
                        "review", rs.getLong("table_review")),
                ts(rs, "table_started_at"), rs.getString("table_error")));

        String align = rs.getString("align_status");
        out.add(new Stage("align", "表格歸類與維度對齊", "EXTRACTED".equals(table)
                ? status(align, "ALIGNING", "ALIGNED") : ("SKIPPED".equals(table) ? "SKIPPED" : "WAITING"), align,
                counts("categorized", rs.getLong("categorized"), "factsWithDimensions", rs.getLong("with_dims"),
                        "summaries", rs.getLong("table_summaries")),
                ts(rs, "align_started_at"), rs.getString("align_error")));
        return out;
    }

    /** 各 worker 的狀態值 → 共通狀態。 */
    private static String status(String raw, String running, String done) {
        if (raw == null) {
            return "WAITING";
        }
        if (raw.equals(running)) {
            return "RUNNING";
        }
        if (raw.equals(done)) {
            return "DONE";
        }
        return switch (raw) {
            case "PENDING" -> "QUEUED";
            case "FAILED" -> "FAILED";
            case "SKIPPED" -> "SKIPPED";
            default -> raw;
        };
    }

    private static Map<String, Object> counts(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private static Instant ts(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }
}
