package io.docrefinery.storage.table;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 查詢與人工修正用的表格事實明細（含資料庫主鍵與對齊後的標準化欄位）。
 *
 * @param id         事實主鍵（table_fact.id）
 * @param rowNo      列號（0 起）
 * @param colNo      欄號（0 起）
 * @param rowLabels  列標籤路徑
 * @param colLabels  欄標籤路徑
 * @param period     期間（西元年或 YYYY-MM）
 * @param unit       原始單位
 * @param value      解析後的數值
 * @param raw        原始儲存格文字
 * @param valid      是否通過數值驗證
 * @param issue      驗證問題說明
 * @param dimensions 對齊後的維度鍵值對應
 * @param total      是否為彙總格（總計、合計、平均）
 * @param stdValue   換算後的標準數值
 * @param stdUnit    換算後的標準單位
 * @param indicator  對齊後的指標名稱
 */
public record FactDetail(
        long id,
        int rowNo,
        int colNo,
        List<String> rowLabels,
        List<String> colLabels,
        String period,
        String unit,
        BigDecimal value,
        String raw,
        boolean valid,
        String issue,
        Map<String, String> dimensions,
        boolean total,
        BigDecimal stdValue,
        String stdUnit,
        String indicator) {
}
