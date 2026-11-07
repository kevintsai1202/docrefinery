package io.docrefinery.api.index;

import io.docrefinery.core.profile.TopicDefinition;
import io.docrefinery.pipeline.classify.ChunkClassifier;
import io.docrefinery.storage.chunk.ChunkTopicRow;
import io.docrefinery.storage.chunk.ChunkTopicStore;
import io.docrefinery.storage.chunk.ClassifyClaim;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import io.docrefinery.storage.chunk.StoredChunk;
import io.docrefinery.storage.project.ProjectTopicRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 背景議題歸類：專案有議題、解析結果已建索引的文件，每個切塊以 Jev 歸到專案議題或「其他」。
 * 流程：交易內領取（租約）→ 讀切塊與議題 → 交易外呼叫 Jev → 交易內整批寫入。失敗標記 FAILED 並保留原因。
 */
public class ClassifyWorker {

    private static final Logger log = LoggerFactory.getLogger(ClassifyWorker.class);
    private static final int MAX_ERROR_CHARS = 2000;

    private final ChunkTopicStore topics;
    private final DocumentChunkStore chunks;
    private final ProjectTopicRepository projectTopics;
    private final ChunkClassifier classifier;
    private final Clock clock;
    /** 單份文件歸類的租約。 */
    private final Duration lease;
    /** 執行期設定（依專案取門檻與內容上限）；null 用分類器建立時的固定值。 */
    private final io.docrefinery.api.settings.RuntimeSettings settings;

    public ClassifyWorker(ChunkTopicStore topics, DocumentChunkStore chunks, ProjectTopicRepository projectTopics,
            ChunkClassifier classifier, Clock clock, Duration lease) {
        this(topics, chunks, projectTopics, classifier, clock, lease, null);
    }

    public ClassifyWorker(ChunkTopicStore topics, DocumentChunkStore chunks, ProjectTopicRepository projectTopics,
            ChunkClassifier classifier, Clock clock, Duration lease,
            io.docrefinery.api.settings.RuntimeSettings settings) {
        this.settings = settings;
        this.topics = topics;
        this.chunks = chunks;
        this.projectTopics = projectTopics;
        this.classifier = classifier;
        this.clock = clock;
        this.lease = lease;
    }

    /**
     * 處理一份待歸類文件。
     *
     * @return 有領到文件（不論成敗）為 true
     */
    public boolean runOnce() {
        Optional<ClassifyClaim> claimed = topics.claimPending(clock.instant(), lease);
        if (claimed.isEmpty()) {
            return false;
        }
        ClassifyClaim c = claimed.get();
        try {
            List<StoredChunk> list = chunks.listChunks(c.parsedDocumentId());
            List<TopicDefinition> defs = projectTopics.findByProjectIdOrderByOrdinalAsc(c.projectId()).stream()
                    .map(t -> new TopicDefinition(t.getName(), t.getDescription())).toList();
            List<ChunkTopicRow> rows = settings == null ? classifier.classify(c.documentId(), list, defs)
                    : classifier.classify(c.documentId(), list, defs, settings.reviewThreshold(c.projectId()),
                            settings.getInt("classify.max-content-chars", c.projectId()));
            if (!topics.replace(c.documentId(), rows, clock.instant())) {
                // 歸類途中議題被改或重建索引：結果過期捨棄，文件已在 PENDING 等下一輪
                log.info("議題歸類結果過期捨棄 document={}", c.documentId());
                return true;
            }
            log.info("議題歸類完成 document={} chunks={} review={}", c.documentId(), rows.size(),
                    rows.stream().filter(ChunkTopicRow::needsReview).count());
        } catch (RuntimeException e) {
            String error = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.warn("議題歸類失敗 document={}: {}", c.documentId(), error);
            topics.markFailed(c.documentId(),
                    error.length() <= MAX_ERROR_CHARS ? error : error.substring(0, MAX_ERROR_CHARS));
        }
        return true;
    }
}
