package io.docrefinery.storage.schema;

import java.time.LocalDate;
import java.util.List;

/**
 * 維度的一個標準值（正規化對照表的一列）。
 *
 * @param value       標準值，例如「臺北市」
 * @param synonyms    同義詞，例如「台北市」「北市」
 * @param parentValue 上層值（行政區 → 縣市），沒有為 null
 * @param validFrom   生效日（改制用），沒有為 null
 * @param validTo     失效日，沒有為 null
 * @param replacedBy  改制後的標準值，例如臺北縣 → 新北市
 * @param source      BUILTIN／USER／JEV／OPEN_DATA
 */
public record DimensionValueRow(String value, List<String> synonyms, String parentValue, LocalDate validFrom,
                                LocalDate validTo, String replacedBy, String source) {

    public DimensionValueRow {
        synonyms = synonyms == null ? List.of() : List.copyOf(synonyms);
    }
}
