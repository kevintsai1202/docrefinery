package io.docrefinery.storage.chunk;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.storage.PostgresContainers;
import io.docrefinery.storage.StorageTestApplication;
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
 * 切塊議題歸類（V7：document.classify_status、chunk_topic）。
 */
@SpringBootTest(classes = StorageTestApplication.class)
@Testcontainers
class ChunkTopicStoreIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = PostgresContainers.create();

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);
    private static final Duration LEASE = Duration.ofMinutes(10);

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

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM chunk_topic").update();
        jdbc.sql("DELETE FROM document").update();
        jdbc.sql("DELETE FROM document_chunk").update();
        jdbc.sql("DELETE FROM parse_task").update();
        jdbc.sql("DELETE FROM parsed_document").update();
        jdbc.sql("DELETE FROM project_topic").update();
        jdbc.sql("DELETE FROM project WHERE id <> ?").param(DocumentEntity.DEFAULT_PROJECT_ID).update();
    }

    /** 只領取：專案有議題、且解析結果已建好索引的文件。 */
    @Test
    void claimsOnlyIndexedDocumentsInProjectsWithTopics() {
        UUID withTopics = project("有議題", true);
        UUID noTopics = project("沒議題", false);
        UUID parsedId = indexedParsed("a");
        UUID notIndexed = parsedDoc("b");
        UUID inDefault = document(DocumentEntity.DEFAULT_PROJECT_ID, parsedId);
        UUID inNoTopics = document(noTopics, parsedId);
        UUID pendingIndex = document(withTopics, notIndexed);
        UUID ready = document(withTopics, parsedId);

        ClassifyClaim claim = topics.claimPending(NOW, LEASE).orElseThrow();

        assertThat(claim.documentId()).isEqualTo(ready);
        assertThat(claim.projectId()).isEqualTo(withTopics);
        assertThat(claim.parsedDocumentId()).isEqualTo(parsedId);
        assertThat(topics.claimPending(NOW, LEASE)).isEmpty();
        // 租約過期可再領取
        assertThat(topics.claimPending(NOW.plus(Duration.ofMinutes(11)), LEASE)).isPresent();
        assertThat(List.of(inDefault, inNoTopics, pendingIndex)).doesNotContain(claim.documentId());
    }

    @Test
    void replaceStoresResultsAndReviewQueryFindsFlagged() {
        UUID projectId = project("p", true);
        UUID parsedId = indexedParsed("a");
        UUID docId = document(projectId, parsedId);
        topics.claimPending(NOW, LEASE);
        List<StoredChunk> stored = chunks.listChunks(parsedId);
        assertThat(stored).extracting(StoredChunk::ordinal).containsExactly(0, 1);
        assertThat(stored.getFirst().headingPath()).containsExactly("壹、就業");

        topics.replace(docId, List.of(
                new ChunkTopicRow(stored.get(0).id(), "交通", 0.95, Map.of("交通", 0.95, "其他", 0.05), false),
                new ChunkTopicRow(stored.get(1).id(), "其他", 0.7, Map.of("交通", 0.3, "其他", 0.7), true)), NOW);
        // 重跑：再領取一次後整批取代
        jdbc.sql("UPDATE document SET classify_status = 'CLASSIFYING' WHERE id = ?").param(docId).update();
        topics.replace(docId, List.of(
                new ChunkTopicRow(stored.get(0).id(), "交通", 0.95, Map.of("交通", 0.95), false),
                new ChunkTopicRow(stored.get(1).id(), "其他", 0.7, Map.of("其他", 0.7), true)), NOW);

        assertThat(topics.classifyStatus(docId)).contains("CLASSIFIED");
        List<ChunkTopicView> forDoc = topics.forDocument(docId);
        assertThat(forDoc).extracting(ChunkTopicView::topic).containsExactly("交通", "其他");
        assertThat(forDoc.getFirst().pageFrom()).isEqualTo(1);
        List<ChunkTopicView> review = topics.reviewForProject(projectId);
        assertThat(review).singleElement().satisfies(v -> {
            assertThat(v.topic()).isEqualTo("其他");
            assertThat(v.documentId()).isEqualTo(docId);
            assertThat(v.sourceName()).isEqualTo("t.pdf");
        });
    }

    /** 重建索引會換切塊 id：歸類結果連帶刪除，文件重新排入歸類。 */
    @Test
    void reindexCascadesAndResetsClassification() {
        UUID projectId = project("p", true);
        UUID parsedId = indexedParsed("a");
        UUID docId = document(projectId, parsedId);
        topics.claimPending(NOW, LEASE);
        StoredChunk c = chunks.listChunks(parsedId).getFirst();
        topics.replace(docId, List.of(new ChunkTopicRow(c.id(), "交通", 0.9, Map.of(), false)), NOW);

        chunks.replaceChunks(parsedId, "default", List.of(row(0, "新內容")), "m", NOW);

        assertThat(topics.forDocument(docId)).isEmpty();
        assertThat(topics.classifyStatus(docId)).contains("PENDING");
    }

    /** 專案議題改變：專案內文件重新排入歸類，舊結果清除。 */
    @Test
    void resetProjectClearsResults() {
        UUID projectId = project("p", true);
        UUID parsedId = indexedParsed("a");
        UUID docId = document(projectId, parsedId);
        topics.claimPending(NOW, LEASE);
        StoredChunk c = chunks.listChunks(parsedId).getFirst();
        topics.replace(docId, List.of(new ChunkTopicRow(c.id(), "交通", 0.9, Map.of(), false)), NOW);

        assertThat(topics.forDocument(docId)).hasSize(1);

        topics.resetProject(projectId);

        assertThat(topics.forDocument(docId)).isEmpty();
        assertThat(topics.classifyStatus(docId)).contains("PENDING");
    }

    /** 歸類途中議題被改（文件已重設 PENDING）：worker 的舊結果不得寫入，也不得標成 CLASSIFIED。 */
    @Test
    void replaceAfterResetIsDiscarded() {
        UUID projectId = project("p", true);
        UUID parsedId = indexedParsed("a");
        UUID docId = document(projectId, parsedId);
        topics.claimPending(NOW, LEASE);
        StoredChunk c = chunks.listChunks(parsedId).getFirst();

        topics.resetProject(projectId);
        topics.replace(docId, List.of(new ChunkTopicRow(c.id(), "舊議題", 0.9, Map.of(), false)), NOW);

        assertThat(topics.classifyStatus(docId)).contains("PENDING");
        assertThat(topics.forDocument(docId)).isEmpty();
    }

    /** 待審依查詢時的門檻判斷：調低門檻，低信心的切塊立即離開待審（「其他」仍待審），不必重新歸類。 */
    @Test
    void reviewUsesThresholdAtQueryTime() {
        UUID projectId = project("p", true);
        UUID parsedId = indexedParsed("a");
        UUID docId = document(projectId, parsedId);
        topics.claimPending(NOW, LEASE);
        List<StoredChunk> stored = chunks.listChunks(parsedId);
        topics.replace(docId, List.of(new ChunkTopicRow(stored.get(0).id(), "交通", 0.55, Map.of(), true),
                new ChunkTopicRow(stored.get(1).id(), "其他", 0.9, Map.of(), true)), NOW);

        assertThat(topics.reviewForProject(projectId, 0.6)).extracting(ChunkTopicView::topic).containsExactly("交通", "其他");
        assertThat(topics.reviewForProject(projectId, 0.5)).extracting(ChunkTopicView::topic).containsExactly("其他");
        assertThat(topics.forDocument(docId, 0.5)).extracting(ChunkTopicView::needsReview).containsExactly(false, true);
    }

    /** 人工改判：議題改成人工指定、不再待審、保留 AI 原判與覆核者；其他文件的切塊不受影響。 */
    @Test
    void reviewOverridesTopicAndClearsReviewFlag() {
        UUID projectId = project("p", true);
        UUID parsedId = indexedParsed("a");
        UUID docId = document(projectId, parsedId);
        topics.claimPending(NOW, LEASE);
        StoredChunk c = chunks.listChunks(parsedId).getFirst();
        topics.replace(docId, List.of(new ChunkTopicRow(c.id(), "其他", 0.7, Map.of(), true)), NOW);

        assertThat(topics.review(docId, c.id(), "交通", "王小明", NOW)).isTrue();
        assertThat(topics.review(docId, UUID.randomUUID(), "交通", "王小明", NOW)).isFalse();

        ChunkTopicView v = topics.forDocument(docId).getFirst();
        assertThat(v.topic()).isEqualTo("交通");
        assertThat(v.aiTopic()).isEqualTo("其他");
        assertThat(v.needsReview()).isFalse();
        assertThat(v.reviewedBy()).isEqualTo("王小明");
        assertThat(v.reviewedAt()).isEqualTo(NOW);
        assertThat(topics.reviewForProject(projectId)).isEmpty();
    }

    @Test
    void markFailedKeepsError() {
        UUID docId = document(project("p", true), indexedParsed("a"));
        topics.claimPending(NOW, LEASE);

        topics.markFailed(docId, "Jev 呼叫失敗");

        assertThat(topics.classifyStatus(docId)).contains("FAILED");
        assertThat(topics.claimPending(NOW, LEASE)).isEmpty();
    }

    // ---- 測試資料 ----

    private UUID project(String name, boolean withTopics) {
        UUID id = projects.save(ProjectEntity.of("default", name, "gov-statistics", NOW)).getId();
        if (withTopics) {
            projectTopics.save(ProjectTopicEntity.of(id, "交通", "道路", "AI", 0, NOW));
        }
        return id;
    }

    private UUID parsedDoc(String sha) {
        return parsed.save(ParsedDocumentEntity.of("default", sha.repeat(64), "t.pdf", "docling", "1", "1.2", 1, 0,
                "{}", NOW)).getId();
    }

    /** 已建好索引（兩個切塊）的解析結果。 */
    private UUID indexedParsed(String sha) {
        UUID id = parsedDoc(sha);
        chunks.replaceChunks(id, "default", List.of(row(0, "交通內容"), row(1, "其他內容")), "m", NOW);
        return id;
    }

    private UUID document(UUID projectId, UUID parsedId) {
        ParseTaskEntity task = tasks.save(ParseTaskEntity.parsedFromCache("default", "t.pdf", "a".repeat(64),
                "application/pdf", 1, "sources/x", "docling", parsedId, 1, NOW));
        return documents.save(DocumentEntity.of("default", projectId, "t.pdf", "application/pdf", 1, "a".repeat(64),
                task.getId(), NOW)).getId();
    }

    private static ChunkRow row(int ordinal, String content) {
        float[] v = new float[DocumentChunkStore.DIMENSIONS];
        v[0] = 1;
        return new ChunkRow(ordinal, "TEXT", content, List.of("壹、就業"), 1, 1, List.of("#/texts/" + ordinal), v);
    }
}
