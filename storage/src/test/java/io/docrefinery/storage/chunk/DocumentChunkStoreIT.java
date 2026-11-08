package io.docrefinery.storage.chunk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.docrefinery.storage.PostgresContainers;
import io.docrefinery.storage.StorageTestApplication;
import io.docrefinery.storage.document.DocumentEntity;
import io.docrefinery.storage.document.ParsedDocumentEntity;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import java.time.Duration;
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
 * 切塊與向量儲存（V4：pgvector、pg_trgm、document_chunk、parsed_document 索引狀態）。
 */
@SpringBootTest(classes = StorageTestApplication.class)
@Testcontainers
class DocumentChunkStoreIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = PostgresContainers.create();

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);

    @Autowired
    DocumentChunkStore store;
    @Autowired
    ParsedDocumentRepository documents;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ChunkDigestStore digests;
    @Autowired
    io.docrefinery.storage.task.ParseTaskRepository tasks;
    @Autowired
    io.docrefinery.storage.document.DocumentRepository uploads;
    @Autowired
    io.docrefinery.storage.project.ProjectRepository projects;

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM chunk_topic").update();
        jdbc.sql("DELETE FROM document").update();
        jdbc.sql("DELETE FROM parse_task").update();
        jdbc.sql("DELETE FROM chunk_digest").update();
        jdbc.sql("DELETE FROM document_chunk").update();
        jdbc.sql("DELETE FROM parsed_document").update();
        jdbc.sql("DELETE FROM project WHERE id <> ?").param(DocumentEntity.DEFAULT_PROJECT_ID).update();
    }

    @Test
    void newDocumentIsPendingAndClaimedOnce() {
        UUID docId = newDocument("a");

        assertThat(store.claimPending(NOW, Duration.ofMinutes(10))).contains(docId);
        assertThat(store.claimPending(NOW, Duration.ofMinutes(10))).isEmpty();
        // 租約過期（worker 中途死掉）可再被領取
        assertThat(store.claimPending(NOW.plus(Duration.ofMinutes(11)), Duration.ofMinutes(10))).contains(docId);
    }

    @Test
    void replaceStoresChunksAndMarksIndexed() {
        UUID docId = newDocument("a");
        store.claimPending(NOW, Duration.ofMinutes(10));

        store.replaceChunks(docId, "default", List.of(
                row(0, "非典型工作者 79.9 萬人", vec(1, 0)),
                row(1, "失業者 40.4 萬人", vec(0, 1))), "voyage:voyage-4-large", NOW);
        // 重跑會整批取代，不會重複
        store.replaceChunks(docId, "default", List.of(row(0, "非典型工作者 79.9 萬人", vec(1, 0))),
                "voyage:voyage-4-large", NOW);

        assertThat(jdbc.sql("SELECT count(*) FROM document_chunk WHERE document_id = ?").param(docId)
                .query(Long.class).single()).isEqualTo(1);
        assertThat(store.indexStatus(docId)).contains("INDEXED");
    }

    /** 章節摘要：建完索引才領取、切塊找得到所屬章節、重建索引清掉摘要並重新排入、途中被重設的結果捨棄。 */
    @Test
    void digestLifecycle() {
        UUID docId = newDocument("d");
        assertThat(digests.claimPending(NOW, Duration.ofMinutes(10))).isEmpty();
        store.claimPending(NOW, Duration.ofMinutes(10));
        store.replaceChunks(docId, "default", List.of(row(0, "非典型工作者", vec(1, 0)), row(1, "失業者", vec(0, 1))),
                "voyage:voyage-4-large", NOW);

        assertThat(digests.claimPending(NOW, Duration.ofMinutes(10))).contains(docId);
        List<ChunkDigestStore.DigestChunk> chunks = digests.chunks(docId);
        List<UUID> ids = chunks.stream().map(ChunkDigestStore.DigestChunk::id).toList();
        assertThat(digests.replace(docId, List.of(
                new ChunkDigestStore.DigestRow("DOCUMENT", -1, List.of(), ids, 1, 1, "文件摘要", 4, 8, vec(1, 1), 0.9, 0.8, false, false),
                new ChunkDigestStore.DigestRow("SECTION", 0, List.of("壹、就業"), ids, 1, 1, "章節摘要", 4, 8, vec(1, 0), null, null, false, false)),
                "voyage:voyage-4-large", "muse", NOW)).isTrue();
        assertThat(digests.list(docId)).extracting(ChunkDigestStore.StoredDigest::level)
                .containsExactly("DOCUMENT", "SECTION");
        assertThat(digests.sectionOf(ids.get(1))).get().extracting(ChunkDigestStore.StoredDigest::content)
                .isEqualTo("章節摘要");
        // 未檢查品質的章節：補檢查後寫入
        assertThat(digests.uncheckedDocument()).contains(docId);
        UUID section = digests.list(docId).get(1).id();
        digests.updateQuality(section, 0.4, 0.9, true);
        assertThat(digests.uncheckedDocument()).isEmpty();
        assertThat(digests.list(docId).get(1).needsReview()).isTrue();

        // 重建索引：摘要刪除、狀態回 PENDING；舊的領取結果寫入被捨棄
        store.replaceChunks(docId, "default", List.of(row(0, "非典型工作者", vec(1, 0))), "voyage:voyage-4-large", NOW);
        assertThat(digests.list(docId)).isEmpty();
        assertThat(digests.replace(docId, List.of(), "voyage:voyage-4-large", "muse", NOW)).isFalse();
        assertThat(digests.claimPending(NOW, Duration.ofMinutes(10))).contains(docId);
    }

    @Test
    void vectorSearchOrdersByCosineAndKeywordMatchesSubstring() {
        UUID docId = newDocument("a");
        store.replaceChunks(docId, "default", List.of(
                row(0, "非典型工作者 79.9 萬人", vec(1, 0)),
                row(1, "失業者 40.4 萬人", vec(0, 1))), "m", NOW);
        UUID uploadId = attach(docId, DocumentEntity.DEFAULT_PROJECT_ID);

        List<ChunkHit> byVector = store.searchVector(SearchScope.tenant("default"), vec(0.9f, 0.1f), 5);
        List<ChunkHit> byKeyword = store.searchKeyword(SearchScope.tenant("default"), "失業者", 5);

        assertThat(byVector).extracting(ChunkHit::ordinal).containsExactly(0, 1);
        assertThat(byVector.getFirst().score()).isGreaterThan(byVector.get(1).score());
        assertThat(byVector.getFirst().parsedDocumentId()).isEqualTo(docId);
        assertThat(byVector.getFirst().documentId()).isEqualTo(uploadId);
        assertThat(byVector.getFirst().projectId()).isEqualTo(DocumentEntity.DEFAULT_PROJECT_ID);
        assertThat(byVector.getFirst().blockIds()).containsExactly("#/texts/0");
        assertThat(byVector.getFirst().headingPath()).containsExactly("壹、就業");
        assertThat(byKeyword).singleElement().extracting(ChunkHit::ordinal).isEqualTo(1);
        // 其他租戶看不到
        assertThat(store.searchKeyword(SearchScope.tenant("other"), "失業者", 5)).isEmpty();
    }

    /** LIKE 萬用字元要跳脫，不能讓使用者輸入的 % 匹配全部。 */
    @Test
    void keywordEscapesWildcards() {
        UUID docId = newDocument("a");
        store.replaceChunks(docId, "default", List.of(row(0, "比率 8.42%", vec(1, 0)), row(1, "其他內容", vec(0, 1))),
                "m", NOW);
        attach(docId, DocumentEntity.DEFAULT_PROJECT_ID);

        assertThat(store.searchKeyword(SearchScope.tenant("default"), "%", 5)).singleElement().extracting(ChunkHit::ordinal).isEqualTo(0);
    }

    /** 範圍：專案只看該專案文件的切塊；專案＋議題再以該文件的歸類結果篩選。 */
    @Test
    void scopesByProjectAndTopic() {
        UUID projA = project("A");
        UUID projB = project("B");
        UUID parsedA = newDocument("a");
        store.replaceChunks(parsedA, "default", List.of(row(0, "捷運通車", vec(1, 0)), row(1, "長照據點", vec(1, 0))),
                "m", NOW);
        UUID parsedB = newDocument("b");
        store.replaceChunks(parsedB, "default", List.of(row(0, "捷運延伸", vec(1, 0))), "m", NOW);
        UUID docA = attach(parsedA, projA);
        attach(parsedB, projB);
        List<UUID> chunkA = jdbc.sql("SELECT id FROM document_chunk WHERE document_id = ? ORDER BY ordinal")
                .param(parsedA).query(UUID.class).list();
        topic(docA, chunkA.get(0), "交通");
        topic(docA, chunkA.get(1), "長期照顧");

        assertThat(store.searchVector(SearchScope.project("default", projA), vec(1, 0), 10))
                .extracting(ChunkHit::content).containsExactlyInAnyOrder("捷運通車", "長照據點");
        assertThat(store.searchVector(SearchScope.topics("default", projA, List.of("交通")), vec(1, 0), 10))
                .extracting(ChunkHit::content).containsExactly("捷運通車");
        assertThat(store.searchKeyword(SearchScope.topics("default", projA, List.of("交通")), "捷運", 10))
                .extracting(ChunkHit::content).containsExactly("捷運通車");
        assertThat(store.searchKeyword(SearchScope.project("default", projB), "捷運", 10))
                .extracting(ChunkHit::content).containsExactly("捷運延伸");
        assertThat(store.searchVector(SearchScope.tenant("default"), vec(1, 0), 10)).hasSize(3);
    }

    /** 沒有任何文件指向的解析結果（例如結構版本更新後的舊解析）不出現在檢索結果。 */
    @Test
    void orphanParsesAreNotSearchable() {
        UUID orphan = newDocument("o");
        store.replaceChunks(orphan, "default", List.of(row(0, "孤兒切塊", vec(1, 0))), "m", NOW);

        assertThat(store.searchVector(SearchScope.tenant("default"), vec(1, 0), 10)).isEmpty();
        assertThat(store.searchKeyword(SearchScope.tenant("default"), "孤兒", 10)).isEmpty();
    }

    /**
     * 篩選後召回：其他專案有大量更相近的切塊時，限定專案的查詢仍要取回該專案的切塊
     * （HNSW 先取 ef_search 個候選再套 WHERE，未開 iterative scan 時可能全被濾掉）。
     */
    @Test
    void scopedQueryKeepsRecallWhenOtherProjectsDominate() {
        UUID projA = project("A");
        UUID projB = project("B");
        UUID parsedB = newDocument("b");
        List<ChunkRow> many = new java.util.ArrayList<>();
        for (int i = 0; i < 60; i++) {
            many.add(row(i, "B" + i, vec(1, 0.001f * i)));
        }
        store.replaceChunks(parsedB, "default", many, "m", NOW);
        attach(parsedB, projB);
        UUID parsedA = newDocument("a");
        store.replaceChunks(parsedA, "default", List.of(row(0, "A0", vec(0.2f, 1)), row(1, "A1", vec(0.1f, 1))),
                "m", NOW);
        attach(parsedA, projA);

        assertThat(store.searchVector(SearchScope.project("default", projA), vec(1, 0), 5))
                .extracting(ChunkHit::content).containsExactlyInAnyOrder("A0", "A1");
    }

    @Test
    void wrongDimensionIsRejectedBeforeInsert() {
        UUID docId = newDocument("a");

        assertThatThrownBy(() -> store.replaceChunks(docId, "default",
                List.of(new ChunkRow(0, "TEXT", "x", List.of(), 1, 1, List.of("b"), new float[3])), "m", NOW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("1024");
    }

    @Test
    void markFailedKeepsError() {
        UUID docId = newDocument("a");
        store.claimPending(NOW, Duration.ofMinutes(10));

        store.markFailed(docId, "Voyage 呼叫失敗");

        assertThat(store.indexStatus(docId)).contains("FAILED");
        assertThat(store.claimPending(NOW, Duration.ofMinutes(10))).isEmpty();
    }

    private UUID newDocument(String sha) {
        return documents.save(ParsedDocumentEntity.of("default", sha.repeat(64), "t.pdf", "docling", "1",
                "1.2", 1, 0, "{}", NOW)).getId();
    }

    /** 建立文件（一次上傳）指向解析結果。 */
    private UUID attach(UUID parsedId, UUID projectId) {
        UUID taskId = tasks.save(io.docrefinery.storage.task.ParseTaskEntity.parsedFromCache("default", "t.pdf",
                "a".repeat(64), "application/pdf", 1, "sources/x", "docling", parsedId, 1, NOW)).getId();
        return uploads.save(DocumentEntity.of("default", projectId, "t.pdf", "application/pdf", 1, "a".repeat(64),
                taskId, NOW)).getId();
    }

    private UUID project(String name) {
        return projects.save(io.docrefinery.storage.project.ProjectEntity.of("default", name, "gov-statistics", NOW))
                .getId();
    }

    private void topic(UUID documentId, UUID chunkId, String topic) {
        jdbc.sql("""
                INSERT INTO chunk_topic (id, document_id, chunk_id, topic, ai_topic, confidence, probabilities,
                    needs_review, created_at)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, 1.0, '{}'::jsonb, false, now())
                """).params(documentId, chunkId, topic, topic).update();
    }

    private static ChunkRow row(int ordinal, String content, float[] embedding) {
        return new ChunkRow(ordinal, "TEXT", content, List.of("壹、就業"), 1, 1, List.of("#/texts/" + ordinal),
                embedding);
    }

    /** 1024 維向量，只有前兩維有值。 */
    private static float[] vec(float a, float b) {
        float[] v = new float[DocumentChunkStore.DIMENSIONS];
        v[0] = a;
        v[1] = b;
        return v;
    }
}
