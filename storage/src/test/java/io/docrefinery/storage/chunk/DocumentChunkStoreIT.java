package io.docrefinery.storage.chunk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.docrefinery.storage.PostgresContainers;
import io.docrefinery.storage.StorageTestApplication;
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

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM document_chunk").update();
        jdbc.sql("DELETE FROM parsed_document").update();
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

    @Test
    void vectorSearchOrdersByCosineAndKeywordMatchesSubstring() {
        UUID docId = newDocument("a");
        store.replaceChunks(docId, "default", List.of(
                row(0, "非典型工作者 79.9 萬人", vec(1, 0)),
                row(1, "失業者 40.4 萬人", vec(0, 1))), "m", NOW);

        List<ChunkHit> byVector = store.searchVector("default", vec(0.9f, 0.1f), 5);
        List<ChunkHit> byKeyword = store.searchKeyword("default", "失業者", 5);

        assertThat(byVector).extracting(ChunkHit::ordinal).containsExactly(0, 1);
        assertThat(byVector.getFirst().score()).isGreaterThan(byVector.get(1).score());
        assertThat(byVector.getFirst().parsedDocumentId()).isEqualTo(docId);
        assertThat(byVector.getFirst().blockIds()).containsExactly("#/texts/0");
        assertThat(byVector.getFirst().headingPath()).containsExactly("壹、就業");
        assertThat(byKeyword).singleElement().extracting(ChunkHit::ordinal).isEqualTo(1);
        // 其他租戶看不到
        assertThat(store.searchKeyword("other", "失業者", 5)).isEmpty();
    }

    /** LIKE 萬用字元要跳脫，不能讓使用者輸入的 % 匹配全部。 */
    @Test
    void keywordEscapesWildcards() {
        UUID docId = newDocument("a");
        store.replaceChunks(docId, "default", List.of(row(0, "比率 8.42%", vec(1, 0)), row(1, "其他內容", vec(0, 1))),
                "m", NOW);

        assertThat(store.searchKeyword("default", "%", 5)).singleElement().extracting(ChunkHit::ordinal).isEqualTo(0);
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
