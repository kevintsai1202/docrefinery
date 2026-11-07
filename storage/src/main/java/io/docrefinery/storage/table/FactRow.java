package io.docrefinery.storage.table;

import java.math.BigDecimal;
import java.util.List;

/**
 * 要寫入 table_fact 的一格事實（欄位說明見 V11__table_fact.sql）。
 */
public record FactRow(int rowNo, int colNo, List<String> rowLabels, List<String> colLabels, String period,
                      String unit, BigDecimal value, String raw, boolean valid, String issue) {
}
