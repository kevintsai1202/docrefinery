package io.docrefinery.api.index;

import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.pipeline.index.ChunkIndexer;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import io.docrefinery.storage.document.ParsedDocumentEntity;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 背景建索引：解析完成的文件（index_status=PENDING）切塊、向量化後寫入 document_chunk。
 * 流程：交易內領取（租約）→ 交易外讀取與呼叫向量 API → 交易內整批寫入。向量 API 不會卡在資料庫交易裡；
 * worker 中途結束時，租約過期後由下一次領取接手。
 */
public class IndexWorker {

    private static final Logger log = LoggerFactory.getLogger(IndexWorker.class);
    /** 失敗原因保存上限。 */
    private static final int MAX_ERROR_CHARS = 2000;

    private final DocumentChunkStore store;
    private final ParsedDocumentRepository documents;
    private final ChunkIndexer indexer;
    private final Clock clock;
    /** 單份文件建索引的租約；須大於最壞耗時（大型文件的向量 API 呼叫）。 */
    private final Duration lease;

    public IndexWorker(DocumentChunkStore store, ParsedDocumentRepository documents, ChunkIndexer indexer,
            Clock clock, Duration lease) {
        this.store = store;
        this.documents = documents;
        this.indexer = indexer;
        this.clock = clock;
        this.lease = lease;
    }

    /**
     * 處理一份待建索引的文件。
     *
     * @return 有領到文件（不論成敗）為 true；沒有待處理文件為 false
     */
    public boolean runOnce() {
        Optional<UUID> claimed = store.claimPending(clock.instant(), lease);
        if (claimed.isEmpty()) {
            return false;
        }
        UUID id = claimed.get();
        try {
            ParsedDocumentEntity doc = documents.findById(id)
                    .orElseThrow(() -> new IllegalStateException("找不到解析結果 " + id));
            int count = indexer.index(id, doc.getTenantId(), UnifiedDocJson.read(doc.getContent()), clock.instant());
            log.info("建索引完成 parsedDocument={} chunks={}", id, count);
        } catch (RuntimeException e) {
            // 失敗不往外丟，排程繼續處理下一份；原因留在 index_error（不含原文）
            String error = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.warn("建索引失敗 parsedDocument={}: {}", id, error);
            store.markFailed(id, error.length() <= MAX_ERROR_CHARS ? error : error.substring(0, MAX_ERROR_CHARS));
        }
        return true;
    }
}
