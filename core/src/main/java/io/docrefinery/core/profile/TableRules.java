package io.docrefinery.core.profile;

import java.util.List;

/**
 * 一個領域的表格入庫規則（M3）。存在設定頁的「表格規則」（資料庫，可隨時調整、有修改紀錄），
 * 由 api 解析後傳給 pipeline；程式不寫死行業差異。
 *
 * @param unitPatterns  表格單位的正規表示式（第 1 群組為單位），從表名、附近文字與表頭找，例如 {@code 單位\s*[：:]\s*(\S+)}
 * @param labelUnits    列／欄標籤中可辨識的單位字，例如 %、千人、戶；標籤含「(千人)」或整格就是「千人」時採用
 * @param titlePatterns 表名的正規表示式，依序比對（前面的優先），例如 {@code ^(?:附\s*)?表\s*\d+}
 * @param types         表格類型，依序比對規則
 * @param missingMarkers 缺值記號（整格等於其一即視為缺值，不算驗證失敗），例如「---」表示樣本過少
 * @param totalMarkers   彙總標籤（總計、合計、平均…）：該格為彙總值，不是維度值
 * @param unitConversions 單位倍率：原單位 → 標準單位與倍率（千人 → 人 ×1000）
 * @param documentMetadata 文件層 metadata 樣式：欄位（title、publisher、publishDate、period）→ 正規表示式（第 1 群組為值）
 */
public record TableRules(List<String> unitPatterns, List<String> labelUnits, List<String> titlePatterns,
                         List<TableType> types, List<String> missingMarkers, List<String> totalMarkers,
                         java.util.Map<String, UnitConversion> unitConversions,
                         java.util.Map<String, List<String>> documentMetadata) {

    /** 沒有文件 metadata 樣式的規則。 */
    public TableRules(List<String> unitPatterns, List<String> labelUnits, List<String> titlePatterns,
                      List<TableType> types, List<String> missingMarkers, List<String> totalMarkers,
                      java.util.Map<String, UnitConversion> unitConversions) {
        this(unitPatterns, labelUnits, titlePatterns, types, missingMarkers, totalMarkers, unitConversions,
                java.util.Map.of());
    }

    /**
     * 單位換算。
     *
     * @param unit   標準單位
     * @param factor 倍率
     */
    public record UnitConversion(String unit, java.math.BigDecimal factor) {
    }

    /** 沒有表格規則。 */
    public static final TableRules NONE = new TableRules(List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of(), java.util.Map.of(), java.util.Map.of());

    /** 沒有彙總標籤與單位倍率的規則（階段 A 以前的建構方式）。 */
    public TableRules(List<String> unitPatterns, List<String> labelUnits, List<String> titlePatterns,
                      List<TableType> types, List<String> missingMarkers) {
        this(unitPatterns, labelUnits, titlePatterns, types, missingMarkers, List.of(), java.util.Map.of());
    }

    public TableRules {
        unitPatterns = unitPatterns == null ? List.of() : List.copyOf(unitPatterns);
        labelUnits = labelUnits == null ? List.of() : List.copyOf(labelUnits);
        titlePatterns = titlePatterns == null ? List.of() : List.copyOf(titlePatterns);
        types = types == null ? List.of() : List.copyOf(types);
        missingMarkers = missingMarkers == null ? List.of() : List.copyOf(missingMarkers);
        totalMarkers = totalMarkers == null ? List.of() : List.copyOf(totalMarkers);
        unitConversions = unitConversions == null ? java.util.Map.of() : java.util.Map.copyOf(unitConversions);
        documentMetadata = documentMetadata == null ? java.util.Map.of() : java.util.Map.copyOf(documentMetadata);
    }

    /** 是否有設定表格類型（沒有就不做表格入庫）。 */
    public boolean enabled() {
        return !types.isEmpty();
    }
}
