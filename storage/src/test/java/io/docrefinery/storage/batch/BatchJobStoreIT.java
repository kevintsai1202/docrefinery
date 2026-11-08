package io.docrefinery.storage.batch;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.storage.PostgresContainers;
import io.docrefinery.storage.StorageTestApplication;
import io.docrefinery.storage.document.DocumentEntity;
import io.docrefinery.storage.document.ParsedDocumentEntity;
import io.docrefinery.storage.document.ParsedDocumentRepository;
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

/**
 * 批次任務：重新摘要的重設（略過摘要中的、兩份文件共用一份解析結果）、依各文件狀態推導進度、結束時間只寫一次。
 */
@SpringBootTest(classes = StorageTestApplication.class)
@Testcontainers
class BatchJobStoreIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = PostgresContainers.create();

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);

    @Autowired
    BatchJobStore store;
    @Autowired
    ParsedDocumentRepository parsed;
    @Autowired
    io.docrefinery.storage.task.ParseTaskRepository tasks;
    @Autowired
    io.docrefinery.storage.document.DocumentRepository uploads;
    @Autowired
    io.docrefinery.storage.project.ProjectRepository projects;
    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM batch_job").update();
        jdbc.sql("DELETE FROM document").update();
        jdbc.sql("DELETE FROM parse_task").update();
        jdbc.sql("DELETE FROM parsed_document").update();
        jdbc.sql("DELETE FROM project WHERE id <> ?").param(DocumentEntity.DEFAULT_PROJECT_ID).update();
    }

    @Test
    void redigestBatchDerivesProgressFromStatuses() {
        UUID project = projects.save(io.docrefinery.storage.project.ProjectEntity.of("default", "p", "gov-statistics",
                NOW)).getId();
        UUID shared = parsedDoc("a", "DIGESTED");
        UUID busy = parsedDoc("b", "DIGESTING");
        UUID d1 = attach(shared, project, "1");
        UUID d2 = attach(shared, project, "2");
        UUID d3 = attach(busy, project, "3");

        BatchJobStore.Reset r = store.resetDigest(List.of(d1, d2, d3));
        // 共用解析結果的兩份都算重設；摘要中的略過
        assertThat(r.reset()).containsExactlyInAnyOrder(d1, d2);
        assertThat(r.skipped()).containsExactly(d3);

        UUID id = store.create(project, BatchJobStore.REDIGEST, "digest", "重新摘要", r.reset(), 1, "tester", NOW);
        BatchJobStore.BatchRow b = store.get(id).orElseThrow();
        assertThat(store.items(b)).extracting(BatchJobStore.Item::status).containsExactly("WAITING", "WAITING");

        jdbc.sql("UPDATE parsed_document SET digest_status = 'DIGESTED' WHERE id = ?").param(shared).update();
        assertThat(store.items(b)).extracting(BatchJobStore.Item::status).containsExactly("DONE", "DONE");
        assertThat(store.cost(b)).isEmpty();

        store.markFinished(id, NOW);
        store.markFinished(id, NOW.plusSeconds(60));
        assertThat(store.get(id).orElseThrow().finishedAt()).isEqualTo(NOW);
        assertThat(store.list(project, 10)).hasSize(1);
    }

    private UUID parsedDoc(String sha, String digest) {
        UUID id = parsed.save(ParsedDocumentEntity.of("default", sha.repeat(64), "t.pdf", "docling", "1", "1.2", 1, 0,
                "{}", NOW)).getId();
        jdbc.sql("UPDATE parsed_document SET index_status = 'INDEXED', digest_status = ? WHERE id = ?")
                .param(digest).param(id).update();
        return id;
    }

    private UUID attach(UUID parsedId, UUID projectId, String name) {
        UUID taskId = tasks.save(io.docrefinery.storage.task.ParseTaskEntity.parsedFromCache("default", name + ".pdf",
                "a".repeat(64), "application/pdf", 1, "sources/x", "docling", parsedId, 1, NOW)).getId();
        return uploads.save(DocumentEntity.of("default", projectId, name + ".pdf", "application/pdf", 1,
                "a".repeat(64), taskId, NOW)).getId();
    }
}
