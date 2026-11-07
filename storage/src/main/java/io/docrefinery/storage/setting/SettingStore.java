package io.docrefinery.storage.setting;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 執行期設定的存取（setting_value、setting_audit）。只存被改過的值；值的型別與範圍檢查在 api 的設定清單。
 */
@Component
public class SettingStore {

    private final JdbcClient jdbc;

    public SettingStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 某範圍內被改過的值（鍵 → 值）；projectId 為 null 取全域。 */
    public Map<String, String> values(String tenantId, UUID projectId) {
        Map<String, String> m = new LinkedHashMap<>();
        jdbc.sql("SELECT key, value FROM setting_value WHERE tenant_id = :t AND project_id IS NOT DISTINCT FROM :p")
                .param("t", tenantId).param("p", projectId, java.sql.Types.OTHER)
                .query((rs, n) -> m.put(rs.getString("key"), rs.getString("value"))).list();
        return m;
    }

    /** 設定值；與目前值相同時不寫入也不留稽核。 */
    @Transactional
    public void upsert(String tenantId, UUID projectId, String key, String value, String actor, Instant now) {
        String old = current(tenantId, projectId, key);
        if (Objects.equals(old, value)) {
            return;
        }
        jdbc.sql("""
                INSERT INTO setting_value (id, tenant_id, project_id, key, value, updated_by, updated_at)
                VALUES (:id, :t, :p, :k, :v, :a, :now)
                ON CONFLICT (tenant_id, project_id, key) DO UPDATE SET value = EXCLUDED.value,
                    updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at
                """)
                .param("id", UUID.randomUUID()).param("t", tenantId).param("p", projectId, java.sql.Types.OTHER)
                .param("k", key).param("v", value).param("a", actor).param("now", Timestamp.from(now)).update();
        audit(tenantId, projectId, key, old, value, actor, now);
    }

    /** 重設為設定檔預設（刪除資料列）；原本就是預設時不留稽核。 */
    @Transactional
    public void reset(String tenantId, UUID projectId, String key, String actor, Instant now) {
        String old = current(tenantId, projectId, key);
        if (old == null) {
            return;
        }
        jdbc.sql("DELETE FROM setting_value WHERE tenant_id = :t AND project_id IS NOT DISTINCT FROM :p AND key = :k")
                .param("t", tenantId).param("p", projectId, java.sql.Types.OTHER).param("k", key).update();
        audit(tenantId, projectId, key, old, null, actor, now);
    }

    /** 某鍵的修改紀錄（全域與各專案），新到舊。 */
    public List<SettingAudit> history(String tenantId, String key) {
        return jdbc.sql("""
                SELECT * FROM setting_audit WHERE tenant_id = :t AND key = :k ORDER BY changed_at DESC, id
                """).param("t", tenantId).param("k", key).query(this::row).list();
    }

    /** 最近的修改紀錄（全部鍵），新到舊。 */
    public List<SettingAudit> recent(String tenantId, int limit) {
        return jdbc.sql("SELECT * FROM setting_audit WHERE tenant_id = :t ORDER BY changed_at DESC LIMIT :n")
                .param("t", tenantId).param("n", limit).query(this::row).list();
    }

    /** 單筆稽核（還原用）。 */
    public Optional<SettingAudit> audit(UUID auditId) {
        return jdbc.sql("SELECT * FROM setting_audit WHERE id = ?").param(auditId).query(this::row).optional();
    }

    private String current(String tenantId, UUID projectId, String key) {
        return jdbc.sql("""
                SELECT value FROM setting_value WHERE tenant_id = :t AND project_id IS NOT DISTINCT FROM :p AND key = :k
                FOR UPDATE
                """).param("t", tenantId).param("p", projectId, java.sql.Types.OTHER).param("k", key)
                .query(String.class).optional().orElse(null);
    }

    private void audit(String tenantId, UUID projectId, String key, String old, String value, String actor,
            Instant now) {
        jdbc.sql("""
                INSERT INTO setting_audit (id, tenant_id, project_id, key, old_value, new_value, actor, changed_at)
                VALUES (:id, :t, :p, :k, :o, :n, :a, :now)
                """)
                .param("id", UUID.randomUUID()).param("t", tenantId).param("p", projectId, java.sql.Types.OTHER)
                .param("k", key).param("o", old).param("n", value).param("a", actor)
                .param("now", Timestamp.from(now)).update();
    }

    private SettingAudit row(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new SettingAudit(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
                rs.getString("key"), rs.getString("old_value"), rs.getString("new_value"), rs.getString("actor"),
                rs.getTimestamp("changed_at").toInstant());
    }
}
