package io.docrefinery.storage.domain;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 自訂領域的存取（domain_profile）。內建領域是 profiles/*.yaml，不在這裡。
 */
@Component
public class DomainProfileStore {

    private final JdbcClient jdbc;

    public DomainProfileStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 一個自訂領域。
     *
     * @param seedTopicsJson 預設議題 JSON 陣列 [{name, description}]
     * @param baseDomain     表格範本沿用的領域，可為 null
     */
    public record Row(String id, String name, String description, String seedTopicsJson, String baseDomain,
                      Instant updatedAt) {
    }

    /** 全部自訂領域，依名稱排序。 */
    public List<Row> list() {
        return jdbc.sql("""
                SELECT id, name, description, seed_topics::text AS seed_topics, base_domain, updated_at
                FROM domain_profile ORDER BY name
                """).query((rs, n) -> new Row(rs.getString("id"), rs.getString("name"), rs.getString("description"),
                rs.getString("seed_topics"), rs.getString("base_domain"), rs.getTimestamp("updated_at").toInstant())).list();
    }

    public Optional<Row> find(String id) {
        return list().stream().filter(r -> r.id().equals(id)).findFirst();
    }

    /** 新增或更新。 */
    public void save(Row r) {
        jdbc.sql("""
                INSERT INTO domain_profile (id, name, description, seed_topics, base_domain, updated_at)
                VALUES (?, ?, ?, CAST(? AS jsonb), ?, ?)
                ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, description = EXCLUDED.description,
                    seed_topics = EXCLUDED.seed_topics, base_domain = EXCLUDED.base_domain, updated_at = EXCLUDED.updated_at
                """).params(r.id(), r.name(), r.description(), r.seedTopicsJson(), r.baseDomain(),
                Timestamp.from(r.updatedAt())).update();
    }

    public void delete(String id) {
        jdbc.sql("DELETE FROM domain_profile WHERE id = ?").param(id).update();
    }

    /** 用這個領域的專案數（有專案在用就不能刪）。 */
    public int projectsUsing(String id) {
        return jdbc.sql("SELECT count(*) FROM project WHERE domain = ?").param(id).query(Integer.class).single();
    }
}
