package io.docrefinery.storage.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.docrefinery.core.task.TaskStatus;
import io.docrefinery.storage.PostgresContainers;
import io.docrefinery.storage.StorageTestApplication;
import io.docrefinery.storage.document.DocumentHeader;
import io.docrefinery.storage.document.ParsedDocumentEntity;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 任務與解析結果的資料庫整合測試（Testcontainers PostgreSQL；Flyway 建表、Hibernate validate 比對）。
 */
@SpringBootTest(classes = StorageTestApplication.class)
@Testcontainers
class ParseTaskRepositoryIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = PostgresContainers.create();

    /** 固定的「現在」，避免測試受時鐘影響；截到微秒以符合 PostgreSQL 精度。 */
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);
    private static final Duration LEASE = Duration.ofMinutes(20);

    @Autowired
    ParseTaskRepository tasks;
    @Autowired
    ParseTaskBatchRepository batches;
    @Autowired
    ParsedDocumentRepository documents;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        batches.deleteAll();
        tasks.deleteAll();
        documents.deleteAll();
    }

    @Test
    void savesAndLoadsQueuedTask() {
        ParseTaskEntity saved = tasks.save(queued("a.pdf", "sha-a", NOW));

        ParseTaskEntity loaded = tasks.findById(saved.getId()).orElseThrow();
        assertThat(loaded.getStatus()).isEqualTo(TaskStatus.QUEUED);
        assertThat(loaded.getTenantId()).isEqualTo("default");
        assertThat(loaded.getSourceName()).isEqualTo("a.pdf");
        assertThat(loaded.getBatchSize()).isEqualTo(5);
        assertThat(loaded.getCreatedAt()).isEqualTo(NOW);
    }

    /** 撿任務：依建立時間取最早的 QUEUED；租約未過期的 PARSING 不可撿。 */
    @Test
    void claimsOldestQueuedAndSkipsActiveLease() {
        ParseTaskEntity busy = queued("busy.pdf", "sha-busy", NOW.minusSeconds(30));
        busy.startParsing(NOW, LEASE);
        tasks.save(busy);
        ParseTaskEntity older = tasks.save(queued("old.pdf", "sha-old", NOW.minusSeconds(20)));
        tasks.save(queued("new.pdf", "sha-new", NOW.minusSeconds(10)));

        Optional<ParseTaskEntity> claimed = tx.execute(s -> tasks.lockNextClaimable(NOW));

        assertThat(claimed).map(ParseTaskEntity::getId).contains(older.getId());
    }

    /** 租約過期的 PARSING（worker 當掉）可被重新認領。 */
    @Test
    void reclaimsExpiredLease() {
        ParseTaskEntity stale = queued("stale.pdf", "sha-stale", NOW.minusSeconds(3600));
        stale.startParsing(NOW.minus(LEASE).minusSeconds(60), LEASE);
        tasks.save(stale);

        Optional<ParseTaskEntity> claimed = tx.execute(s -> tasks.lockNextClaimable(NOW));

        assertThat(claimed).map(ParseTaskEntity::getId).contains(stale.getId());
    }

    /** FOR UPDATE SKIP LOCKED：兩個 worker 同時撿，不會拿到同一筆。 */
    @Test
    void concurrentClaimsGetDifferentTasks() throws Exception {
        tasks.save(queued("1.pdf", "sha-1", NOW.minusSeconds(20)));
        tasks.save(queued("2.pdf", "sha-2", NOW.minusSeconds(10)));
        CountDownLatch firstLocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        CompletableFuture<UUID> first = CompletableFuture.supplyAsync(() -> tx.execute(s -> {
            UUID id = tasks.lockNextClaimable(NOW).orElseThrow().getId();
            firstLocked.countDown();
            await(release);
            return id;
        }));
        assertThat(firstLocked.await(10, TimeUnit.SECONDS)).isTrue();
        UUID second = tx.execute(s -> tasks.lockNextClaimable(NOW).orElseThrow().getId());
        release.countDown();

        assertThat(second).isNotEqualTo(first.get(10, TimeUnit.SECONDS));
    }

    @Test
    void findsActiveTaskBySha() {
        tasks.save(queued("a.pdf", "sha-dup", NOW));

        assertThat(tasks.findFirstByTenantIdAndSourceSha256AndStatusInOrderByCreatedAtAsc(
                "default", "sha-dup", List.of(TaskStatus.QUEUED, TaskStatus.PARSING))).isPresent();
        assertThat(tasks.findFirstByTenantIdAndSourceSha256AndStatusInOrderByCreatedAtAsc(
                "default", "sha-dup", List.of(TaskStatus.PARSED))).isEmpty();
    }

    /** 失敗未達上限退回排隊；達上限轉 FAILED。 */
    @Test
    void failedAttemptRequeuesUntilExhausted() {
        ParseTaskEntity task = queued("f.pdf", "sha-f", NOW);
        task.startParsing(NOW, LEASE);
        task.failedAttempt("第一次逾時", NOW);
        assertThat(task.getStatus()).isEqualTo(TaskStatus.QUEUED);
        assertThat(task.getLeaseExpiresAt()).isNull();

        task.startParsing(NOW, LEASE);
        task.startParsing(NOW, LEASE);
        task.failedAttempt("第三次逾時", NOW);

        assertThat(task.getAttempts()).isEqualTo(3);
        assertThat(task.getStatus()).isEqualTo(TaskStatus.FAILED);
        assertThat(task.getLastError()).isEqualTo("第三次逾時");
    }

    /** 批次結果存 jsonb：必須是真正的 JSON（可用 ->> 取值），不是被包成字串。 */
    @Test
    void storesBatchContentAsRealJsonb() {
        ParseTaskEntity task = tasks.save(queued("j.pdf", "sha-j", NOW));
        batches.save(ParseTaskBatchEntity.of(task.getId(), 0, 1, 5, "{\"sourceName\":\"j.pdf\",\"pages\":[]}", NOW));

        String name = jdbc.queryForObject("SELECT content->>'sourceName' FROM parse_task_batch WHERE task_id = ?",
                String.class, task.getId());
        assertThat(name).isEqualTo("j.pdf");
        assertThat(batches.findByTaskIdOrderByBatchNoAsc(task.getId())).singleElement()
                .satisfies(b -> assertThat(b.getLastPage()).isEqualTo(5));
    }

    @Test
    void deletesBatchesOfTask() {
        ParseTaskEntity task = tasks.save(queued("d.pdf", "sha-d", NOW));
        batches.save(ParseTaskBatchEntity.of(task.getId(), 0, 1, 5, "{}", NOW));
        batches.save(ParseTaskBatchEntity.of(task.getId(), 1, 6, 8, "{}", NOW));

        tx.executeWithoutResult(s -> batches.deleteByTaskId(task.getId()));

        assertThat(batches.findByTaskIdOrderByBatchNoAsc(task.getId())).isEmpty();
    }

    /** 同一批次編號不可重複寫入（避免兩個 worker 重複解析同一批）。 */
    @Test
    void rejectsDuplicateBatchNumber() {
        ParseTaskEntity task = tasks.save(queued("b.pdf", "sha-b", NOW));
        batches.saveAndFlush(ParseTaskBatchEntity.of(task.getId(), 0, 1, 5, "{}", NOW));

        assertThatThrownBy(() -> batches.saveAndFlush(ParseTaskBatchEntity.of(task.getId(), 0, 1, 5, "{}", NOW)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /** 解析快取：同租戶、同雜湊、同引擎、同結構版本只能有一筆。 */
    @Test
    void parsedDocumentCacheKeyIsUnique() {
        documents.saveAndFlush(document("sha-c"));

        assertThat(documents.findHeaderByCacheKey("default", "sha-c", "docling-serve", "1.1")).isPresent();
        assertThat(documents.findHeaderByCacheKey("default", "sha-c", "docling-serve", "1.2")).isEmpty();
        assertThatThrownBy(() -> documents.saveAndFlush(document("sha-c")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /**
     * 標頭查詢：issues 由資料庫產生欄位從 content 取出（寫入時算一次），
     * 查詢標頭不讀 content，大文件開檢視工具時不必搬整份 JSON。
     */
    @Test
    void headerReadsIssuesFromGeneratedColumnWithoutContent() {
        ParsedDocumentEntity doc = documents.saveAndFlush(ParsedDocumentEntity.of("default", "sha-h", "h.pdf",
                "docling-serve", "1.38.2", "1.2", 3, 2,
                "{\"pages\":[],\"issues\":[{\"component\":\"pipeline\",\"message\":\"逾時\",\"pageNo\":2},"
                        + "{\"component\":null,\"message\":\"整份\",\"pageNo\":null}]}", NOW));

        DocumentHeader header = documents.findHeaderById(doc.getId()).orElseThrow();

        assertThat(header.sourceName()).isEqualTo("h.pdf");
        assertThat(header.sourceSha256()).isEqualTo("sha-h");
        assertThat(header.pageCount()).isEqualTo(3);
        assertThat(header.issuesJson()).contains("逾時", "整份");
        assertThat(documents.findHeaderById(java.util.UUID.randomUUID())).isEmpty();
    }

    /** content 沒有 issues 欄位時（舊資料）產生欄位為空陣列。 */
    @Test
    void generatedIssuesDefaultsToEmptyArray() {
        ParsedDocumentEntity doc = documents.saveAndFlush(document("sha-noissues"));

        assertThat(documents.findHeaderById(doc.getId()).orElseThrow().issuesJson()).isEqualTo("[]");
    }

    @Test
    void cacheHitTaskIsCreatedParsed() {
        ParsedDocumentEntity doc = documents.save(document("sha-hit"));

        ParseTaskEntity task = tasks.save(ParseTaskEntity.parsedFromCache("default", "hit.pdf", "sha-hit",
                "application/pdf", 10, "sources/sha-hit", "docling-serve", doc.getId(), 12, NOW));

        assertThat(tasks.findById(task.getId()).orElseThrow()).satisfies(t -> {
            assertThat(t.getStatus()).isEqualTo(TaskStatus.PARSED);
            assertThat(t.getParsedDocumentId()).isEqualTo(doc.getId());
            assertThat(t.getPagesDone()).isEqualTo(12);
            assertThat(t.getTotalPages()).isEqualTo(12);
        });
    }

    private static ParseTaskEntity queued(String name, String sha, Instant createdAt) {
        return ParseTaskEntity.queued("default", name, sha, "application/pdf", 100, "sources/" + sha,
                "docling-serve", 5, 3, createdAt);
    }

    private static ParsedDocumentEntity document(String sha) {
        return ParsedDocumentEntity.of("default", sha, "x.pdf", "docling-serve", "1.38.2", "1.1", 12, 0,
                "{\"pages\":[]}", NOW);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
