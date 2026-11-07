package io.docrefinery.pipeline.table;

import java.math.BigDecimal;
import java.util.List;

/**
 * 表格的一格事實（長格式）。
 *
 * @param row       原表格的列（0 起）
 * @param col       原表格的欄（0 起）
 * @param rowLabels 列標籤路徑（上層分組在前，例如 [性別, 男性 (千人)]）
 * @param colLabels 欄標籤路徑（多層表頭由上而下）
 * @param period    期間（西元年或 YYYY-MM），找不到為 null
 * @param unit      單位（%、千人…），找不到為 null
 * @param value     數值；缺值或無法解析為 null
 * @param raw       原始儲存格文字
 * @param valid     是否通過驗證
 * @param issue     驗證問題或處理說明，沒有為 null
 */
public record NormalizedFact(int row, int col, List<String> rowLabels, List<String> colLabels, String period,
                             String unit, BigDecimal value, String raw, boolean valid, String issue) {

    public NormalizedFact {
        rowLabels = List.copyOf(rowLabels);
        colLabels = List.copyOf(colLabels);
    }
}
