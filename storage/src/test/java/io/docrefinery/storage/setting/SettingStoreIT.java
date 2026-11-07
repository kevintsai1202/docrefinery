package io.docrefinery.storage.setting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.docrefinery.storage.PostgresContainers;
import io.docrefinery.storage.StorageTestApplication;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 執行期設定（V10）：全域與專案範圍的值、每次修改留稽核、還原。
 */
@SpringBootTest(classes = StorageTestApplication.class)
@Testcontainers
class SettingStoreIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = PostgresContainers.create();

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);
    private static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Autowired
    SettingStore store;
    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM setting_audit").update();
        jdbc.sql("DELETE FROM setting_value").update();
    }

    @Test
    void globalAndProjectValuesAreSeparate() {
        store.upsert("default", null, "classify.review-threshold", "0.5", "王小明", NOW);
        store.upsert("default", PROJECT, "classify.review-threshold", "0.7", "王小明", NOW);

        assertThat(store.values("default", null)).containsEntry("classify.review-threshold", "0.5").hasSize(1);
        assertThat(store.values("default", PROJECT)).containsEntry("classify.review-threshold", "0.7").hasSize(1);
    }

    /** 全域值沒有專案 id：同一鍵仍只能有一筆（NULL 不得被視為不同）。 */
    @Test
    void globalKeyIsUnique() {
        jdbc.sql("INSERT INTO setting_value (id, tenant_id, project_id, key, value, updated_by, updated_at)"
                + " VALUES (gen_random_uuid(), 'default', NULL, 'k', '1', 'a', now())").update();

        assertThatThrownBy(() -> jdbc.sql("INSERT INTO setting_value (id, tenant_id, project_id, key, value, updated_by,"
                + " updated_at) VALUES (gen_random_uuid(), 'default', NULL, 'k', '2', 'a', now())").update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /** 每次修改（含重設）都留稽核：舊值 → 新值；重設後回到預設（沒有資料列）。 */
    @Test
    void upsertAndResetAreAudited() {
        store.upsert("default", null, "search.min-score", "0.4", "王小明", NOW);
        store.upsert("default", null, "search.min-score", "0.3", "李大華", NOW.plusSeconds(1));
        store.reset("default", null, "search.min-score", "王小明", NOW.plusSeconds(2));

        assertThat(store.values("default", null)).doesNotContainKey("search.min-score");
        List<SettingAudit> history = store.history("default", "search.min-score");
        assertThat(history).extracting(SettingAudit::newValue).containsExactly(null, "0.3", "0.4");
        assertThat(history).extracting(SettingAudit::oldValue).containsExactly("0.3", "0.4", null);
        assertThat(history.getFirst().actor()).isEqualTo("王小明");
        assertThat(store.audit(history.get(1).id())).hasValueSatisfying(a -> assertThat(a.newValue()).isEqualTo("0.3"));
    }

    @Test
    void sameValueIsNotAudited() {
        store.upsert("default", null, "search.rerank", "true", "a", NOW);
        store.upsert("default", null, "search.rerank", "true", "a", NOW);

        assertThat(store.history("default", "search.rerank")).hasSize(1);
    }
}
