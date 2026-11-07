package io.docrefinery.storage.summary;

import java.util.List;
import java.util.UUID;

/**
 * 摘要的輸入切塊（已歸類到某議題，不含「其他」）。
 *
 * @param topic       議題
 * @param chunkId     切塊 id
 * @param ordinal     切塊序號
 * @param pageFrom    起始頁
 * @param headingPath 標題路徑
 * @param content     內容
 * @param needsReview 是否仍待審（預設不納入摘要）
 */
public record SummaryInput(String topic, UUID chunkId, int ordinal, int pageFrom, List<String> headingPath,
        String content, boolean needsReview) {
}
