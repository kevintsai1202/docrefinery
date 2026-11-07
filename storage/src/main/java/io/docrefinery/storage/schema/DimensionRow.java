package io.docrefinery.storage.schema;

import java.util.List;

/**
 * 專案的一個維度（屬性）與其標準值。
 *
 * @param code        穩定代碼，例如 region、sex（事實的 dimensions 以此為鍵）
 * @param name        顯示名稱，例如縣市
 * @param description 說明
 * @param required    必填：表格缺少時標待審
 * @param source      TEMPLATE／USER／AI
 * @param values      標準值與同義詞
 */
public record DimensionRow(String code, String name, String description, boolean required, String source,
                           List<DimensionValueRow> values) {

    public DimensionRow {
        values = values == null ? List.of() : List.copyOf(values);
    }
}
