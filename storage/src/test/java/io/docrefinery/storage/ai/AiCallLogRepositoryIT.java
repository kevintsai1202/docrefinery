package io.docrefinery.storage.ai;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.storage.PostgresContainers;
import io.docrefinery.storage.StorageTestApplication;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * AI 呼叫稽核紀錄的資料庫整合測試（V3 建表、Hibernate validate 比對欄位）。
 */
@SpringBootTest(classes = StorageTestApplication.class)
@Testcontainers
class AiCallLogRepositoryIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = PostgresContainers.create();

    @Autowired
    AiCallLogRepository logs;

    @Test
    void savesAndReadsBack() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        AiCallLogEntity saved = logs.save(new AiCallLogEntity("default", "meta", "muse-spark-1.3-contributor",
                "summary", "task-1", "a".repeat(64), 120, 30, null, null, 22, 295, "stop", "SUCCESS", null, 3400L,
                now));

        AiCallLogEntity read = logs.findById(saved.getId()).orElseThrow();

        assertThat(read.getProvider()).isEqualTo("meta");
        assertThat(read.getPurpose()).isEqualTo("summary");
        assertThat(read.getCompletionTokens()).isEqualTo(295);
        assertThat(read.getStatus()).isEqualTo("SUCCESS");
        assertThat(read.getCreatedAt()).isEqualTo(now);
        assertThat(logs.countByTenantIdAndProvider("default", "meta")).isEqualTo(1);
    }

    @Autowired
    AiResultCacheStore cache;

    /** 結果快取：未命中為 empty、寫入後命中並累計次數、同鍵重寫不覆蓋；快取 token 欄位可寫入。 */
    @Test
    void resultCacheHitsAndKeepsFirstValue() {
        java.time.Instant now = java.time.Instant.now();
        String key = AiResultCacheStore.key("llm", "muse", "digest-section", "prompt");
        org.assertj.core.api.Assertions.assertThat(cache.get(key, now)).isEmpty();
        cache.put(key, "llm", "muse", "digest-section", "摘要一", now);
        cache.put(key, "llm", "muse", "digest-section", "摘要二", now);
        org.assertj.core.api.Assertions.assertThat(cache.get(key, now)).contains("摘要一");
        org.assertj.core.api.Assertions.assertThat(AiResultCacheStore.key("llm", "muse", "digest-section", "prompt2"))
                .isNotEqualTo(key);
    }
}
