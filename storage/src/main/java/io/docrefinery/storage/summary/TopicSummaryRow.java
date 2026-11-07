package io.docrefinery.storage.summary;

import java.util.List;
import java.util.UUID;

/**
 * 要寫入的一個議題摘要。
 *
 * @param topic                 議題
 * @param pointsJson            重點陣列 JSON（格式見 V9 註解）
 * @param chunkIds              用到的切塊
 * @param fingerprint           輸入指紋
 * @param excludedPendingReview 因待審未納入的切塊數
 * @param model                 模型
 */
public record TopicSummaryRow(String topic, String pointsJson, List<UUID> chunkIds, String fingerprint,
        int excludedPendingReview, String model) {
}
