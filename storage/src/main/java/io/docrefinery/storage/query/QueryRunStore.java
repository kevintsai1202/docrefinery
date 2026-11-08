package io.docrefinery.storage.query;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 查詢 agent 的執行紀錄（query_run、query_step）。
 */
@Component
public class QueryRunStore {

    /** 一次提問。 */
    public record Run(UUID id, UUID projectId, String question, String answersJson, String status, String questionType,
                      String strategy, String outcomeJson, String error, Instant createdAt, Instant finishedAt) {
    }

    /** 一個步驟。 */
    public record Step(long id, int ordinal, String action, String label, String status, String detailJson,
                       Instant startedAt, Instant finishedAt) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json = JsonMapper.builder().build();

    public QueryRunStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public UUID create(UUID projectId, String question, Map<String, String> answers, Instant now) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO query_run (id, project_id, question, answers, status, created_at)
                VALUES (:id, :p, :q, CAST(:a AS jsonb), 'RUNNING', :now)
                """).param("id", id).param("p", projectId).param("q", question)
                .param("a", json.writeValueAsString(answers == null ? Map.of() : answers))
                .param("now", Timestamp.from(now)).update();
        return id;
    }

    /** 開始一個步驟，回傳步驟 id。 */
    public long startStep(UUID runId, String action, String label, Instant now) {
        return jdbc.sql("""
                INSERT INTO query_step (run_id, ordinal, action, label, status, started_at)
                VALUES (:r, (SELECT coalesce(max(ordinal), 0) + 1 FROM query_step WHERE run_id = :r), :a, :l, 'RUNNING', :now)
                RETURNING id
                """).param("r", runId).param("a", action).param("l", label).param("now", Timestamp.from(now))
                .query(Long.class).single();
    }

    /** 結束步驟（DONE／FAILED／SKIPPED）並寫入成果。 */
    public void finishStep(long stepId, String status, Object detail, Instant now) {
        jdbc.sql("UPDATE query_step SET status = :s, detail = CAST(:d AS jsonb), finished_at = :now WHERE id = :id")
                .param("s", status).param("d", json.writeValueAsString(detail == null ? Map.of() : detail))
                .param("now", Timestamp.from(now)).param("id", stepId).update();
    }

    /** 記錄問題類型與策略。 */
    public void setPlan(UUID runId, String questionType, String strategy) {
        jdbc.sql("UPDATE query_run SET question_type = coalesce(:t, question_type), strategy = coalesce(:s, strategy) WHERE id = :id")
                .param("t", questionType).param("s", strategy).param("id", runId).update();
    }

    /** 結束（ANSWERED／CLARIFY／FAILED）。 */
    public void finish(UUID runId, String status, Object outcome, String error, Instant now) {
        jdbc.sql("""
                UPDATE query_run SET status = :s, outcome = CAST(:o AS jsonb), error = :e, finished_at = :now WHERE id = :id
                """).param("s", status).param("o", outcome == null ? null : json.writeValueAsString(outcome))
                .param("e", error).param("now", Timestamp.from(now)).param("id", runId).update();
        // 執行中失敗時，仍在 RUNNING 的步驟一併標記失敗
        if ("FAILED".equals(status)) {
            jdbc.sql("UPDATE query_step SET status = 'FAILED', finished_at = :now WHERE run_id = :id AND status = 'RUNNING'")
                    .param("now", Timestamp.from(now)).param("id", runId).update();
        }
    }

    public Optional<Run> get(UUID runId) {
        return jdbc.sql("SELECT * FROM query_run WHERE id = ?").param(runId).query((rs, n) -> run(rs)).optional();
    }

    public List<Run> list(UUID projectId, int limit) {
        return jdbc.sql("SELECT * FROM query_run WHERE project_id = ? ORDER BY created_at DESC LIMIT ?")
                .param(projectId).param(limit).query((rs, n) -> run(rs)).list();
    }

    public List<Step> steps(UUID runId) {
        return jdbc.sql("SELECT * FROM query_step WHERE run_id = ? ORDER BY ordinal").param(runId)
                .query((rs, n) -> new Step(rs.getLong("id"), rs.getInt("ordinal"), rs.getString("action"),
                        rs.getString("label"), rs.getString("status"), rs.getString("detail"),
                        rs.getTimestamp("started_at").toInstant(), ts(rs, "finished_at")))
                .list();
    }

    private static Run run(ResultSet rs) throws SQLException {
        return new Run(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getString("question"),
                rs.getString("answers"), rs.getString("status"), rs.getString("question_type"), rs.getString("strategy"),
                rs.getString("outcome"), rs.getString("error"), rs.getTimestamp("created_at").toInstant(),
                ts(rs, "finished_at"));
    }

    private static Instant ts(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }
}
