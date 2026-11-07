package io.docrefinery.storage.schema;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 專案表格種類與維度的存取。寫入以代碼 upsert（保留 id），刪除明確處理；每個有變動的項目寫一筆修改紀錄。
 */
@Component
public class ProjectSchemaStore {

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final JsonMapper json = JsonMapper.builder().build();

    public ProjectSchemaStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 專案的表格種類，依順序。 */
    public List<CategoryRow> categories(UUID projectId) {
        return jdbc.sql("""
                SELECT code, name, description, keywords, expected_dimensions, source
                FROM project_table_category WHERE project_id = ? ORDER BY ordinal
                """).param(projectId)
                .query((rs, n) -> new CategoryRow(rs.getString("code"), rs.getString("name"),
                        rs.getString("description"), json.readValue(rs.getString("keywords"), STRING_LIST),
                        json.readValue(rs.getString("expected_dimensions"), STRING_LIST), rs.getString("source")))
                .list();
    }

    /** 專案的維度與標準值，依順序。 */
    public List<DimensionRow> dimensions(UUID projectId) {
        Map<UUID, DimensionRow> dims = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT id, code, name, description, required, source FROM project_dimension
                WHERE project_id = ? ORDER BY ordinal
                """).param(projectId).query((rs, n) -> dims.put(rs.getObject("id", UUID.class),
                new DimensionRow(rs.getString("code"), rs.getString("name"), rs.getString("description"),
                        rs.getBoolean("required"), rs.getString("source"), List.of()))).list();
        if (dims.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<DimensionValueRow>> values = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT dimension_id, value, synonyms, parent_value, valid_from, valid_to, replaced_by, source
                FROM project_dimension_value WHERE dimension_id IN (:ids) ORDER BY ordinal
                """).param("ids", dims.keySet()).query((rs, n) -> values
                .computeIfAbsent(rs.getObject("dimension_id", UUID.class), k -> new ArrayList<>())
                .add(new DimensionValueRow(rs.getString("value"), json.readValue(rs.getString("synonyms"), STRING_LIST),
                        rs.getString("parent_value"), date(rs.getDate("valid_from")), date(rs.getDate("valid_to")),
                        rs.getString("replaced_by"), rs.getString("source")))).list();
        List<DimensionRow> out = new ArrayList<>();
        dims.forEach((id, d) -> out.add(new DimensionRow(d.code(), d.name(), d.description(), d.required(),
                d.source(), values.getOrDefault(id, List.of()))));
        return out;
    }

    /**
     * 整批取代表格種類：依代碼 upsert（保留 id），清單中沒有的刪除；內容有變的寫修改紀錄。
     *
     * @return 是否有任何變動
     */
    @Transactional
    public boolean replaceCategories(UUID projectId, List<CategoryRow> rows, String actor, Instant now) {
        Map<String, CategoryRow> before = new LinkedHashMap<>();
        categories(projectId).forEach(c -> before.put(c.code(), c));
        boolean changed = false;
        for (int i = 0; i < rows.size(); i++) {
            CategoryRow c = rows.get(i);
            CategoryRow old = before.remove(c.code());
            jdbc.sql("""
                    INSERT INTO project_table_category (id, project_id, code, name, description, keywords,
                        expected_dimensions, ordinal, source, updated_at)
                    VALUES (:id, :project, :code, :name, :desc, CAST(:keywords AS jsonb), CAST(:dims AS jsonb),
                        :ordinal, :source, :now)
                    ON CONFLICT (project_id, code) DO UPDATE SET name = EXCLUDED.name,
                        description = EXCLUDED.description, keywords = EXCLUDED.keywords,
                        expected_dimensions = EXCLUDED.expected_dimensions, ordinal = EXCLUDED.ordinal,
                        source = EXCLUDED.source, updated_at = EXCLUDED.updated_at
                    """)
                    .param("id", UUID.randomUUID()).param("project", projectId).param("code", c.code())
                    .param("name", c.name()).param("desc", c.description())
                    .param("keywords", json.writeValueAsString(c.keywords()))
                    .param("dims", json.writeValueAsString(c.expectedDimensions())).param("ordinal", i)
                    .param("source", c.source()).param("now", Timestamp.from(now)).update();
            if (!Objects.equals(old, c)) {
                audit(projectId, "category:" + c.code(), old, c, actor, now);
                changed = true;
            }
        }
        for (CategoryRow removed : before.values()) {
            jdbc.sql("DELETE FROM project_table_category WHERE project_id = ? AND code = ?")
                    .param(projectId).param(removed.code()).update();
            audit(projectId, "category:" + removed.code(), removed, null, actor, now);
            changed = true;
        }
        return changed;
    }

    /**
     * 整批取代維度（含各自的標準值）：維度依代碼 upsert，標準值整份取代；清單中沒有的維度刪除。
     *
     * @return 是否有任何變動
     */
    @Transactional
    public boolean replaceDimensions(UUID projectId, List<DimensionRow> rows, String actor, Instant now) {
        Map<String, DimensionRow> before = new LinkedHashMap<>();
        dimensions(projectId).forEach(d -> before.put(d.code(), d));
        boolean changed = false;
        for (int i = 0; i < rows.size(); i++) {
            DimensionRow d = rows.get(i);
            DimensionRow old = before.remove(d.code());
            UUID id = jdbc.sql("""
                    INSERT INTO project_dimension (id, project_id, code, name, description, required, ordinal,
                        source, updated_at)
                    VALUES (:id, :project, :code, :name, :desc, :required, :ordinal, :source, :now)
                    ON CONFLICT (project_id, code) DO UPDATE SET name = EXCLUDED.name,
                        description = EXCLUDED.description, required = EXCLUDED.required,
                        ordinal = EXCLUDED.ordinal, source = EXCLUDED.source, updated_at = EXCLUDED.updated_at
                    RETURNING id
                    """)
                    .param("id", UUID.randomUUID()).param("project", projectId).param("code", d.code())
                    .param("name", d.name()).param("desc", d.description()).param("required", d.required())
                    .param("ordinal", i).param("source", d.source()).param("now", Timestamp.from(now))
                    .query(UUID.class).single();
            if (!Objects.equals(old, d)) {
                jdbc.sql("DELETE FROM project_dimension_value WHERE dimension_id = ?").param(id).update();
                for (int j = 0; j < d.values().size(); j++) {
                    insertValue(id, d.values().get(j), j);
                }
                audit(projectId, "dimension:" + d.code(), old, d, actor, now);
                changed = true;
            }
        }
        for (DimensionRow removed : before.values()) {
            jdbc.sql("DELETE FROM project_dimension WHERE project_id = ? AND code = ?")
                    .param(projectId).param(removed.code()).update();
            audit(projectId, "dimension:" + removed.code(), removed, null, actor, now);
            changed = true;
        }
        return changed;
    }

    private void insertValue(UUID dimensionId, DimensionValueRow v, int ordinal) {
        jdbc.sql("""
                INSERT INTO project_dimension_value (id, dimension_id, value, synonyms, parent_value, valid_from,
                    valid_to, replaced_by, ordinal, source)
                VALUES (:id, :dim, :value, CAST(:synonyms AS jsonb), :parent, :from, :to, :replaced, :ordinal, :source)
                """)
                .param("id", UUID.randomUUID()).param("dim", dimensionId).param("value", v.value())
                .param("synonyms", json.writeValueAsString(v.synonyms())).param("parent", v.parentValue())
                .param("from", v.validFrom() == null ? null : Date.valueOf(v.validFrom()))
                .param("to", v.validTo() == null ? null : Date.valueOf(v.validTo()))
                .param("replaced", v.replacedBy()).param("ordinal", ordinal).param("source", v.source())
                .update();
    }

    /** 專案的定義修改紀錄，新到舊，最多 limit 筆。 */
    public List<SchemaAudit> history(UUID projectId, int limit) {
        return jdbc.sql("""
                SELECT target, old_value, new_value, actor, changed_at FROM project_schema_audit
                WHERE project_id = ? ORDER BY changed_at DESC LIMIT ?
                """).param(projectId).param(limit)
                .query((rs, n) -> new SchemaAudit(rs.getString("target"), rs.getString("old_value"),
                        rs.getString("new_value"), rs.getString("actor"),
                        rs.getTimestamp("changed_at").toInstant()))
                .list();
    }

    /** 專案是否已有任何定義（套用範本前判斷）。 */
    public boolean isEmpty(UUID projectId) {
        return jdbc.sql("""
                SELECT NOT EXISTS (SELECT 1 FROM project_table_category WHERE project_id = :p)
                   AND NOT EXISTS (SELECT 1 FROM project_dimension WHERE project_id = :p)
                """).param("p", projectId).query(Boolean.class).single();
    }

    private void audit(UUID projectId, String target, Object oldValue, Object newValue, String actor, Instant now) {
        jdbc.sql("""
                INSERT INTO project_schema_audit (id, project_id, target, old_value, new_value, actor, changed_at)
                VALUES (:id, :project, :target, CAST(:old AS jsonb), CAST(:new AS jsonb), :actor, :now)
                """)
                .param("id", UUID.randomUUID()).param("project", projectId).param("target", target)
                .param("old", oldValue == null ? null : json.writeValueAsString(oldValue))
                .param("new", newValue == null ? null : json.writeValueAsString(newValue))
                .param("actor", actor).param("now", Timestamp.from(now)).update();
    }

    private static LocalDate date(Date d) {
        return d == null ? null : d.toLocalDate();
    }
}
