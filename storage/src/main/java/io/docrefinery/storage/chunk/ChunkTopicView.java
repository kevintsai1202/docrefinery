package io.docrefinery.storage.chunk;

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
 * @param topic       議題或「其他」
 * @param confidence  信心
 * @param needsReview 是否待覆核
 */
public record ChunkTopicView(UUID documentId, String sourceName, UUID chunkId, int ordinal, String kind, int pageFrom,
        List<String> headingPath, String content, String topic, double confidence, boolean needsReview) {
}
