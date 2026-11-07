package io.docrefinery.storage.table;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * 對齊用的表格與其事實（只讀需要的欄位）。
 *
 * @param tableId 表格 id
 * @param title   表名
 * @param facts   事實
 */
public record AlignTable(UUID tableId, String title, List<Fact> facts) {

    /** 一格事實。 */
    public record Fact(long id, int rowNo, List<String> rowLabels, List<String> colLabels, String unit,
                       BigDecimal value, String period) {
    }
}
