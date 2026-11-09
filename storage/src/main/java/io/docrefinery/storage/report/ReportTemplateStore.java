package io.docrefinery.storage.report;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 報告樣板的存取（report_template）。全域樣板 project_id 為 NULL；專案可有自己的版本，同 key 時專案版本優先。
 * 內建範本由 api 啟動時寫入（upsertBuiltin）；之後的樣板編輯器用同一張表。
 */
@Component
public class ReportTemplateStore {

    private final JdbcClient jdbc;

    public ReportTemplateStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 一個樣板（match、spec 為 JSON 字串）。
     *
     * @param projectId 全域樣板為 null
     */
    public record Row(UUID id, UUID projectId, String key, String name, String description, String matchJson,
                      String specJson, boolean builtin, int schemaVersion, Instant updatedAt) {
    }

    /** 寫入或更新一個內建範本（全域）。 */
    public void upsertBuiltin(String key, String name, String description, String matchJson, String specJson, Instant now) {
        jdbc.sql("""
                INSERT INTO report_template (id, project_id, key, name, description, match, spec, builtin, updated_at)
                VALUES (?, NULL, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), TRUE, ?)
                ON CONFLICT ON CONSTRAINT uq_report_template DO UPDATE SET name = EXCLUDED.name,
                    description = EXCLUDED.description, match = EXCLUDED.match, spec = EXCLUDED.spec, updated_at = EXCLUDED.updated_at
                WHERE report_template.builtin
                """).params(UUID.randomUUID(), key, name, description, matchJson, specJson, Timestamp.from(now)).update();
    }

    /** 專案可用的樣板：全域＋專案自己的，同 key 時取專案版本。projectId 為 null 時只有全域。 */
    public List<Row> list(UUID projectId) {
        return jdbc.sql("""
                SELECT DISTINCT ON (key) id, project_id, key, name, description, match::text AS match, spec::text AS spec,
                    builtin, schema_version, updated_at
                FROM report_template
                WHERE project_id IS NULL OR project_id = ?
                ORDER BY key, project_id NULLS LAST
                """).param(projectId).query((rs, n) -> new Row(rs.getObject("id", UUID.class),
                rs.getObject("project_id", UUID.class), rs.getString("key"), rs.getString("name"),
                rs.getString("description"), rs.getString("match"), rs.getString("spec"), rs.getBoolean("builtin"),
                rs.getInt("schema_version"), rs.getTimestamp("updated_at").toInstant())).list();
    }
}
