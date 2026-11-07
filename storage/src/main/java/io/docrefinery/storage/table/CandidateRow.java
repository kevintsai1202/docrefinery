package io.docrefinery.storage.table;

import java.util.List;

/**
 * 對不到維度值的標籤（專案層級）。
 *
 * @param normalizedLabel 正規化鍵
 * @param rawSamples      原始寫法樣本
 * @param groupLabel      所在分組標籤
 * @param occurrences     出現次數
 * @param dimensionCode   建議或指定的維度代碼
 * @param suggestedValue  建議或指定的標準值
 * @param status          PENDING／ACCEPTED／IGNORED
 */
public record CandidateRow(String normalizedLabel, List<String> rawSamples, String groupLabel, int occurrences,
                           String dimensionCode, String suggestedValue, String status) {
}
