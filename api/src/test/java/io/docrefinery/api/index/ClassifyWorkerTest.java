package io.docrefinery.api.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.docrefinery.core.profile.TopicDefinition;
import io.docrefinery.llm.audit.AiCallException;
import io.docrefinery.pipeline.classify.ChunkClassifier;
import io.docrefinery.storage.chunk.ChunkTopicRow;
import io.docrefinery.storage.chunk.ChunkTopicStore;
import io.docrefinery.storage.chunk.ClassifyClaim;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import io.docrefinery.storage.chunk.StoredChunk;
import io.docrefinery.storage.project.ProjectTopicEntity;
import io.docrefinery.storage.project.ProjectTopicRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 背景議題歸類：領取 → 讀切塊與專案議題 → Jev 歸類（交易外）→ 整批寫入；失敗標記 FAILED。
 */
class ClassifyWorkerTest {

    private static final Instant NOW = Instant.parse("2026-11-07T00:00:00Z");
    private final ChunkTopicStore topics = mock(ChunkTopicStore.class);
    private final DocumentChunkStore chunks = mock(DocumentChunkStore.class);
    private final ProjectTopicRepository projectTopics = mock(ProjectTopicRepository.class);
    private final ChunkClassifier classifier = mock(ChunkClassifier.class);
    private final ClassifyWorker worker = new ClassifyWorker(topics, chunks, projectTopics, classifier,
            Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(15));

    private final ClassifyClaim claim = new ClassifyClaim(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private final StoredChunk chunk = new StoredChunk(UUID.randomUUID(), 0, "TEXT", "x", List.of(), 1);

    @Test
    void classifiesClaimedDocument() {
        when(topics.claimPending(NOW, Duration.ofMinutes(15))).thenReturn(Optional.of(claim));
        when(chunks.listChunks(claim.parsedDocumentId())).thenReturn(List.of(chunk));
        when(projectTopics.findByProjectIdOrderByOrdinalAsc(claim.projectId()))
                .thenReturn(List.of(ProjectTopicEntity.of(claim.projectId(), "交通", "道路", "AI", 0, NOW)));
        List<ChunkTopicRow> rows = List.of(new ChunkTopicRow(chunk.id(), "交通", 0.9, Map.of(), false));
        when(classifier.classify(claim.documentId(), List.of(chunk), List.of(new TopicDefinition("交通", "道路"))))
                .thenReturn(rows);
        when(topics.replace(claim.documentId(), rows, NOW)).thenReturn(true);

        assertThat(worker.runOnce()).isTrue();

        verify(topics).replace(claim.documentId(), rows, NOW);
        verify(topics, never()).markFailed(any(), anyString());
    }

    @Test
    void nothingToDo() {
        when(topics.claimPending(any(), any())).thenReturn(Optional.empty());

        assertThat(worker.runOnce()).isFalse();
    }

    @Test
    void failureIsMarked() {
        when(topics.claimPending(any(), any())).thenReturn(Optional.of(claim));
        when(chunks.listChunks(any())).thenReturn(List.of(chunk));
        when(projectTopics.findByProjectIdOrderByOrdinalAsc(any())).thenReturn(List.of());
        when(classifier.classify(any(), any(), any())).thenThrow(new AiCallException("HTTP 401"));

        assertThat(worker.runOnce()).isTrue();

        verify(topics).markFailed(eq(claim.documentId()), org.mockito.ArgumentMatchers.contains("401"));
    }
}
