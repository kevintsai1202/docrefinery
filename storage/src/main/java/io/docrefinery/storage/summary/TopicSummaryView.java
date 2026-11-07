package io.docrefinery.storage.summary;

import java.time.Instant;
import java.util.UUID;

/**
 * 議題摘要的檢視。
 *
 * @param documentId            文件
 * @param sourceName            檔名
 * @param topic                 議題
 * @param pointsJson            重點陣列 JSON
 * @param excludedPendingReview 因待審未納入的切塊數
 * @param model                 模型
 * @param createdAt             產生時間
 */
public record TopicSummaryView(UUID documentId, String sourceName, String topic, String pointsJson,
        int excludedPendingReview, String model, Instant createdAt) {
}
