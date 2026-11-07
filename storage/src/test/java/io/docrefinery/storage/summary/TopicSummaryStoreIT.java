package io.docrefinery.storage.summary;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.storage.PostgresContainers;
import io.docrefinery.storage.StorageTestApplication;
import io.docrefinery.storage.chunk.ChunkRow;
import io.docrefinery.storage.chunk.ChunkTopicRow;
import io.docrefinery.storage.chunk.ChunkTopicStore;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import io.docrefinery.storage.chunk.StoredChunk;
import io.docrefinery.storage.document.DocumentEntity;
import io.docrefinery.storage.document.DocumentRepository;
import io.docrefinery.storage.document.ParsedDocumentEntity;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import io.docrefinery.storage.project.ProjectEntity;
import io.docrefinery.storage.project.ProjectRepository;
import io.docrefinery.storage.project.ProjectTopicEntity;
import io.docrefinery.storage.project.ProjectTopicRepository;
import io.docrefinery.storage.task.ParseTaskEntity;
import io.docrefinery.storage.task.ParseTaskRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
 * 報告×議題摘要（V9）：領取、讀輸入、指紋、過期寫入防護、與歸類／索引重設連動。
 */
@SpringBootTest(classes = StorageTestApplication.class)
@Testcontainers
class TopicSummaryStoreIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = PostgresContainers.create();

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);
    private static final Duration LEASE = Duration.ofMinutes(10);

    @Autowired
    TopicSummaryStore summaries;
    @Autowired
    ChunkTopicStore topics;
    @Autowired
    DocumentChunkStore chunks;
    @Autowired
    ParsedDocumentRepository parsed;
    @Autowired
    ParseTaskRepository tasks;
    @Autowired
    DocumentRepository documents;
    @Autowired
    ProjectRepository projects;
    @Autowired
    ProjectTopicRepository projectTopics;
    @Autowired
    JdbcClient jdbc;

    private UUID projectId;
    private UUID parsedId;
    private UUID docId;
    private List<StoredChunk> stored;

    @BeforeEach
    void setUp() {
        jdbc.sql("DELETE FROM topic_summary").update();
        jdbc.sql("DELETE FROM chunk_topic").update();
        jdbc.sql("DELETE FROM document").update();
        jdbc.sql("DELETE FROM document_chunk").update();
        jdbc.sql("DELETE FROM parse_task").update();
        jdbc.sql("DELETE FROM parsed_document").update();
        jdbc.sql("DELETE FROM project_topic").update();
        jdbc.sql("DELETE FROM project WHERE id <> ?").param(DocumentEntity.DEFAULT_PROJECT_ID).update();

        projectId = projects.save(ProjectEntity.of("default", "p", "gov-statistics", NOW)).getId();
        projectTopics.save(ProjectTopicEntity.of(projectId, "交通", null, "AI", 0, NOW));
        parsedId = parsed.save(ParsedDocumentEntity.of("default", "a".repeat(64), "r.pdf", "docling", "1", "1.2", 2, 0,
                "{}", NOW)).getId();
        chunks.replaceChunks(parsedId, "default", List.of(row(0, "捷運通車"), row(1, "公車路線"), row(2, "天氣"),
                row(3, "道路")), "m", NOW);
        UUID taskId = tasks.save(ParseTaskEntity.parsedFromCache("default", "r.pdf", "a".repeat(64), "application/pdf",
                1, "sources/x", "docling", parsedId, 2, NOW)).getId();
        docId = documents.save(DocumentEntity.of("default", projectId, "r.pdf", "application/pdf", 1, "a".repeat(64),
                taskId, NOW)).getId();
        stored = chunks.listChunks(parsedId);
        topics.claimPending(NOW, LEASE);
        topics.replace(docId, List.of(
                new ChunkTopicRow(stored.get(0).id(), "交通", 0.9, Map.of(), false),
                new ChunkTopicRow(stored.get(1).id(), "交通", 0.4, Map.of(), true),
                new ChunkTopicRow(stored.get(2).id(), "其他", 0.9, Map.of(), true),
                new ChunkTopicRow(stored.get(3).id(), "交通", 0.8, Map.of(), false)), NOW);
    }

    /** 歸類完成後才可領取；輸入不含「其他」，待審切塊另計。 */
    @Test
    void claimsClassifiedDocumentAndReadsInputs() {
        assertThat(summaries.claimPending(NOW, LEASE)).contains(docId);
        assertThat(summaries.claimPending(NOW, LEASE)).isEmpty();

        List<SummaryInput> inputs = summaries.inputs(docId);
        assertThat(inputs).extracting(SummaryInput::topic).containsOnly("交通");
        assertThat(inputs).extracting(SummaryInput::content).containsExactly("捷運通車", "公車路線", "道路");
        assertThat(inputs).extracting(SummaryInput::needsReview).containsExactly(false, true, false);
    }

    /** 寫入結果：指紋可讀回；不在保留清單的議題刪除；已重設（非 SUMMARIZING）時捨棄。 */
    @Test
    void applyWritesUnderGuardAndDeletesDroppedTopics() {
        summaries.claimPending(NOW, LEASE);
        assertThat(summaries.apply(docId, List.of(summary("交通", "fp1"), summary("舊議題", "fp0")),
                Set.of("交通", "舊議題"), NOW)).isTrue();
        assertThat(summaries.fingerprints(docId)).containsEntry("交通", "fp1").containsEntry("舊議題", "fp0");

        // 重跑：只保留交通（未改寫，沿用），舊議題刪除
        jdbc.sql("UPDATE document SET summary_status = 'SUMMARIZING' WHERE id = ?").param(docId).update();
        assertThat(summaries.apply(docId, List.of(), Set.of("交通"), NOW)).isTrue();
        assertThat(summaries.fingerprints(docId)).containsOnlyKeys("交通");
        assertThat(summaries.summaryStatus(docId)).contains("SUMMARIZED");

        // 途中被重設：寫入捨棄
        jdbc.sql("UPDATE document SET summary_status = 'PENDING' WHERE id = ?").param(docId).update();
        assertThat(summaries.apply(docId, List.of(summary("交通", "fp2")), Set.of("交通"), NOW)).isFalse();
        assertThat(summaries.fingerprints(docId)).containsEntry("交通", "fp1");

        List<TopicSummaryView> views = summaries.forProjectTopic(projectId, "交通");
        assertThat(views).singleElement().satisfies(v -> {
            assertThat(v.documentId()).isEqualTo(docId);
            assertThat(v.sourceName()).isEqualTo("r.pdf");
            assertThat(v.pointsJson()).contains("要點");
        });
    }

    /** 重設連動：人工改判、議題變更、重建索引都讓摘要重新排入；後兩者另刪除既有摘要。 */
    @Test
    void resetsCascadeFromClassificationAndIndex() {
        summaries.claimPending(NOW, LEASE);
        summaries.apply(docId, List.of(summary("交通", "fp1")), Set.of("交通"), NOW);

        topics.review(docId, stored.get(1).id(), "交通", "王小明", NOW);
        assertThat(summaries.summaryStatus(docId)).contains("PENDING");
        assertThat(summaries.fingerprints(docId)).containsKey("交通");

        topics.resetProject(projectId);
        assertThat(summaries.summaryStatus(docId)).contains("PENDING");
        assertThat(summaries.fingerprints(docId)).isEmpty();

        summaries.claimPending(NOW, LEASE);
        jdbc.sql("UPDATE document SET classify_status = 'CLASSIFIED', summary_status = 'SUMMARIZING' WHERE id = ?")
                .param(docId).update();
        summaries.apply(docId, List.of(summary("交通", "fp1")), Set.of("交通"), NOW);
        chunks.replaceChunks(parsedId, "default", List.of(row(0, "新內容")), "m", NOW);
        assertThat(summaries.summaryStatus(docId)).contains("PENDING");
        assertThat(summaries.fingerprints(docId)).isEmpty();
    }

    /** 歸類重新完成時摘要重新排入（保留既有摘要，靠指紋決定要不要重做）。 */
    @Test
    void classificationCompletionRequeuesSummary() {
        summaries.claimPending(NOW, LEASE);
        summaries.apply(docId, List.of(summary("交通", "fp1")), Set.of("交通"), NOW);

        jdbc.sql("UPDATE document SET classify_status = 'CLASSIFYING' WHERE id = ?").param(docId).update();
        topics.replace(docId, List.of(new ChunkTopicRow(stored.get(0).id(), "交通", 0.9, Map.of(), false)), NOW);

        assertThat(summaries.summaryStatus(docId)).contains("PENDING");
        assertThat(summaries.fingerprints(docId)).containsKey("交通");
    }

    @Test
    void markFailedKeepsError() {
        summaries.claimPending(NOW, LEASE);
        summaries.markFailed(docId, "Muse 逾時");

        assertThat(summaries.summaryStatus(docId)).contains("FAILED");
        assertThat(summaries.claimPending(NOW, LEASE)).isEmpty();
    }

    private TopicSummaryRow summary(String topic, String fingerprint) {
        return new TopicSummaryRow(topic, "[{\"text\":\"要點\",\"sources\":[]}]", List.of(stored.get(0).id()),
                fingerprint, 1, "muse");
    }

    private static ChunkRow row(int ordinal, String content) {
        float[] v = new float[DocumentChunkStore.DIMENSIONS];
        v[0] = 1;
        return new ChunkRow(ordinal, "TEXT", content, List.of("壹、交通"), 1, 1, List.of("#/texts/" + ordinal), v);
    }
}
