package io.docrefinery.pipeline.summary;

import java.util.List;
import java.util.UUID;

/**
 * 一個議題的摘要結果。
 *
 * @param topic    議題
 * @param points   重點
 * @param chunkIds 摘要用到的切塊（輸入）
 */
public record TopicSummaryResult(String topic, List<SummaryPoint> points, List<UUID> chunkIds) {
}
