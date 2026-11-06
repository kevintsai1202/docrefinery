package io.docrefinery.api.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.pipeline.index.ChunkIndexer;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import io.docrefinery.storage.document.ParsedDocumentEntity;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 背景建索引：領取 → 讀解析結果 → 切塊向量化入庫；失敗標記 FAILED 並保留原因。
 */
class IndexWorkerTest {

    private static final Instant NOW = Instant.parse("2026-11-06T00:00:00Z");
    private final DocumentChunkStore store = mock(DocumentChunkStore.class);
    private final ParsedDocumentRepository documents = mock(ParsedDocumentRepository.class);
    private final ChunkIndexer indexer = mock(ChunkIndexer.class);
    private final IndexWorker worker = new IndexWorker(store, documents, indexer,
            Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(10));

    @Test
    void indexesClaimedDocument() {
        UUID id = UUID.randomUUID();
        when(store.claimPending(NOW, Duration.ofMinutes(10))).thenReturn(Optional.of(id));
        when(documents.findById(id)).thenReturn(Optional.of(entity()));

        assertThat(worker.runOnce()).isTrue();

        verify(indexer).index(eq(id), eq("default"), any(UnifiedDoc.class), eq(NOW));
        verify(store, never()).markFailed(any(), anyString());
    }

    @Test
    void nothingToDo() {
        when(store.claimPending(any(), any())).thenReturn(Optional.empty());

        assertThat(worker.runOnce()).isFalse();
    }

    /** 失敗不往外丟（排程繼續處理下一份），狀態標記 FAILED。 */
    @Test
    void failureIsMarked() {
        UUID id = UUID.randomUUID();
        when(store.claimPending(any(), any())).thenReturn(Optional.of(id));
        when(documents.findById(id)).thenReturn(Optional.of(entity()));
        when(indexer.index(any(), any(), any(), any())).thenThrow(new IllegalStateException("Voyage 呼叫失敗"));

        assertThat(worker.runOnce()).isTrue();

        verify(store).markFailed(eq(id), org.mockito.ArgumentMatchers.contains("Voyage 呼叫失敗"));
    }

    private static ParsedDocumentEntity entity() {
        UnifiedDoc doc = new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "t.pdf", "sha", new EngineInfo("t", "1"),
                Instant.EPOCH, List.of(new Page(1, null, null,
                        List.of(new TextBlock("p", 1, null, false, TextRole.PARAGRAPH, "內文。", null)))));
        return ParsedDocumentEntity.of("default", "a".repeat(64), "t.pdf", "docling", "1", "1.2", 1, 0,
                UnifiedDocJson.write(doc), NOW);
    }
}
