package io.docrefinery.storage.document;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.storage.PostgresContainers;
import io.docrefinery.storage.StorageTestApplication;
import io.docrefinery.storage.task.ParseTaskEntity;
import io.docrefinery.storage.task.ParseTaskRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 文件處理樣本（samples）：id 對應（parsed_document vs document）、標題／副標、新的在前、上限 8 筆、無資料為空陣列。 */
@SpringBootTest(classes = StorageTestApplication.class)
@Testcontainers
class DocumentTimelineStoreIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = PostgresContainers.create();

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);

    @Autowired
    DocumentTimelineStore store;
    @Autowired
    ParsedDocumentRepository parsed;
    @Autowired
    ParseTaskRepository tasks;
    @Autowired
    DocumentRepository uploads;
    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM document").update();
        jdbc.sql("DELETE FROM parse_task").update();
        jdbc.sql("DELETE FROM parsed_document").update();
    }

    @Test
    void unknownDocumentIsEmpty() {
        assertThat(store.samples(UUID.randomUUID())).isEmpty();
    }

    @Test
    void emptyDocumentHasAllSixKeysWithEmptyLists() {
        Ids ids = document();
        var samples = store.samples(ids.doc).orElseThrow();
        assertThat(samples).containsOnlyKeys("index", "digest", "classify", "summary", "table", "align");
        assertThat(samples.values()).allSatisfy(l -> assertThat(l).isEmpty());
    }

    @Test
    void eachStageReturnsTitleSubNewestFirst() {
        Ids ids = document();
        UUID c0 = chunk(ids.parsed, 0, "[\"第一章\",\"第三章 調查結果\"]", "內文零", 12, "TEXT", 0);
        UUID c1 = chunk(ids.parsed, 1, "[]", "沒有標題的內容\n換行後繼續寫下去寫下去寫下去", 13, "TABLE", 1);
        jdbc.sql("""
                INSERT INTO chunk_digest (id, document_id, level, ordinal, heading_path, chunk_ids, page_from, page_to,
                    content, char_count, token_estimate, source_tokens, embedding, embedding_model, created_at)
                VALUES (gen_random_uuid(), ?, 'SECTION', 0, '["第三章 調查結果"]'::jsonb, '[]'::jsonb, 1, 1, ?, 1, 1, 1,
                    array_fill(0, ARRAY[1024])::vector, 'm', ?)
                """).params(ids.parsed, "摘".repeat(70), Timestamp.from(NOW)).update();
        topic(ids.doc, c0, "就業", 0.874, 0);
        topic(ids.doc, c1, "其他", 0.3, 1);
        jdbc.sql("""
                INSERT INTO topic_summary (id, document_id, topic, points, chunk_ids, fingerprint,
                    excluded_pending_review, created_at)
                VALUES (gen_random_uuid(), ?, '就業', '[{"text":"第一個重點"},{"text":"第二個"}]'::jsonb, '[]'::jsonb,
                    'f', 0, ?)
                """).params(ids.doc, Timestamp.from(NOW)).update();
        table(ids, 0, "表1 人口", 5, 120, null, 0);
        table(ids, 1, null, 6, 7, "cross-tab", 1);

        var s = store.samples(ids.doc).orElseThrow();
        // 新的在前：c1（晚建立）排第一
        assertThat(s.get("index")).containsExactly(
                new DocumentTimelineStore.Sample("沒有標題的內容 換行後繼續寫下去寫下去寫下去", "p.13・TABLE"),
                new DocumentTimelineStore.Sample("第三章 調查結果", "p.12・TEXT"));
        assertThat(s.get("digest")).singleElement().satisfies(d -> {
            assertThat(d.title()).isEqualTo("第三章 調查結果");
            assertThat(d.sub()).isEqualTo("摘".repeat(60) + "…");
        });
        assertThat(s.get("classify")).containsExactly(
                new DocumentTimelineStore.Sample("沒有標題的內容 換行後繼續寫下去寫下去寫下去", "→ 其他・信心 30%"),
                new DocumentTimelineStore.Sample("第三章 調查結果", "→ 就業・信心 87%"));
        assertThat(s.get("summary")).containsExactly(new DocumentTimelineStore.Sample("就業", "第一個重點"));
        assertThat(s.get("table")).containsExactly(
                new DocumentTimelineStore.Sample("表 2", "p.6・7 筆數值"),
                new DocumentTimelineStore.Sample("表1 人口", "p.5・120 筆數值"));
        assertThat(s.get("align")).containsExactly(new DocumentTimelineStore.Sample("表 2", "→ cross-tab"));
    }

    @Test
    void capsAtEightNewestFirst() {
        Ids ids = document();
        for (int i = 0; i < 11; i++) {
            chunk(ids.parsed, i, "[\"H" + i + "\"]", "c", 1, "TEXT", i);
        }
        List<DocumentTimelineStore.Sample> index = store.samples(ids.doc).orElseThrow().get("index");
        assertThat(index).hasSize(8);
        assertThat(index.get(0).title()).isEqualTo("H10");
        assertThat(index.get(7).title()).isEqualTo("H3");
    }

    // ---------- 測試資料 ----------

    private record Ids(UUID doc, UUID parsed) {
    }

    private Ids document() {
        UUID parsedId = parsed.save(ParsedDocumentEntity.of("default", UUID.randomUUID().toString().replace("-", "")
                + "0".repeat(32), "a.pdf", "docling", "1", "1.4", 1, 0, "{}", NOW)).getId();
        UUID taskId = tasks.save(ParseTaskEntity.parsedFromCache("default", "a.pdf", "a".repeat(64), "application/pdf", 1,
                "sources/x", "docling", parsedId, 1, NOW)).getId();
        UUID id = uploads.save(DocumentEntity.of("default", DocumentEntity.DEFAULT_PROJECT_ID, "a.pdf",
                "application/pdf", 1, "a".repeat(64), taskId, NOW)).getId();
        return new Ids(id, parsedId);
    }

    /** 建立時間以 offsetSec 錯開，驗證「新的在前」。 */
    private UUID chunk(UUID parsedId, int ordinal, String heading, String content, int page, String kind, int offsetSec) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO document_chunk (id, tenant_id, document_id, ordinal, kind, content, heading_path,
                    page_from, page_to, block_ids, embedding, embedding_model, created_at)
                VALUES (?, 'default', ?, ?, ?, ?, ?::jsonb, ?, ?, '[]'::jsonb, array_fill(0, ARRAY[1024])::vector,
                    'm', ?)
                """).params(id, parsedId, ordinal, kind, content, heading, page, page,
                Timestamp.from(NOW.plusSeconds(offsetSec))).update();
        return id;
    }

    private void topic(UUID docId, UUID chunkId, String topic, double confidence, int offsetSec) {
        jdbc.sql("""
                INSERT INTO chunk_topic (id, document_id, chunk_id, topic, confidence, probabilities, needs_review,
                    created_at, ai_topic)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, '{}'::jsonb, false, ?, ?)
                """).params(docId, chunkId, topic, confidence, Timestamp.from(NOW.plusSeconds(offsetSec)), topic)
                .update();
    }

    private void table(Ids ids, int ordinal, String title, int page, int facts, String category, int offsetSec) {
        jdbc.sql("""
                INSERT INTO doc_table (id, document_id, parsed_id, ordinal, page_no, block_id, title, type_source,
                    type_confidence, header_rows, label_cols, fact_count, invalid_count, issues, needs_review,
                    created_at, category_code)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ?, 'RULE', 0.9, 1, 1, ?, 0, '[]'::jsonb, false, ?, ?)
                """).params(ids.doc, ids.parsed, ordinal, page, "#/tables/" + ordinal, title, facts,
                Timestamp.from(NOW.plusSeconds(offsetSec)), category).update();
    }
}
