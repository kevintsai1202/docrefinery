package io.docrefinery.storage.table;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 一份文件的對齊結果。
 *
 * @param tables 表格的種類與待審原因
 * @param facts  事實的維度、彙總標記與標準值
 */
public record AlignResult(List<Table> tables, List<Fact> facts) {

    /** 表格的種類。 */
    public record Table(UUID tableId, String categoryCode, String categorySource, double categoryConfidence,
                        List<String> issues) {
    }

    /** 事實的對齊。 */
    public record Fact(long id, Map<String, String> dimensions, boolean total, BigDecimal stdValue, String stdUnit,
                       String indicator, String inheritedPeriod) {
    }
}
