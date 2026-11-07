package io.docrefinery.storage.chunk;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 切塊歸類結果的檢視（含溯源）。
 *
 * @param documentId  文件 id
 * @param sourceName  檔名
 * @param chunkId     切塊 id
 * @param ordinal     切塊序號
 * @param kind        切塊類型
 * @param pageFrom    起始頁
 * @param headingPath 標題路徑
 * @param content     切塊內容
 * @param topic       目前的議題或「其他」（人工改判後為人工指定）
 * @param aiTopic     Jev 原判
 * @param confidence  信心
 * @param needsReview 是否待覆核
 * @param reviewedBy  覆核者，未覆核為 null
 * @param reviewedAt  覆核時間，未覆核為 null
 */
public record ChunkTopicView(UUID documentId, String sourceName, UUID chunkId, int ordinal, String kind, int pageFrom,
        List<String> headingPath, String content, String topic, String aiTopic, double confidence,
        boolean needsReview, String reviewedBy, Instant reviewedAt) {
}
