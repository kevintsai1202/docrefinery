package io.docrefinery.storage.chunk;

import java.util.Map;
import java.util.UUID;

/**
 * 一個切塊的歸類結果（寫入 chunk_topic）。
 *
 * @param chunkId       切塊 id
 * @param topic         議題名稱或「其他」
 * @param confidence    Jev 分布集中度
 * @param probabilities 各議題機率
 * @param needsReview   是否待人工覆核
 */
public record ChunkTopicRow(UUID chunkId, String topic, double confidence, Map<String, Double> probabilities,
        boolean needsReview) {
}
