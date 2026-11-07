package io.docrefinery.pipeline.summary;

import java.util.List;
import java.util.UUID;

/**
 * 摘要的一個重點。摘要是導覽用，數字以來源切塊原文為準。
 *
 * @param text        重點文字
 * @param sources     來源切塊（至少一個，皆為輸入中存在的切塊）
 * @param support     Jev 判斷「由來源支持」的機率；沒有 Jev 時為 null
 * @param needsReview 支持機率低於門檻，待人工確認
 */
public record SummaryPoint(String text, List<Source> sources, Double support, boolean needsReview) {

    /**
     * 來源切塊。
     *
     * @param chunkId  切塊 id
     * @param ordinal  切塊序號
     * @param pageFrom 頁碼
     */
    public record Source(UUID chunkId, int ordinal, int pageFrom) {
    }
}
