package io.docrefinery.pipeline.table;

import java.util.List;

/**
 * 正規化後的表格。
 *
 * @param unit       表格單位（「單位：千人」），找不到為 null
 * @param headerRows 判定的標題列數
 * @param labelCols  判定的標籤欄數
 * @param facts      一格一筆的事實
 * @param issues     表格層級的問題（缺列標籤、驗證未過的格數）
 */
public record NormalizedTable(String unit, int headerRows, int labelCols, List<NormalizedFact> facts,
                              List<String> issues) {

    public NormalizedTable {
        facts = List.copyOf(facts);
        issues = List.copyOf(issues);
    }
}
