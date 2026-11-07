package io.docrefinery.core.profile;

import java.util.List;

/**
 * 領域設定中的一種表格類型（M3 表格分類用）。規則判斷不了的表格再交給 Jev，依 {@link #description()} 選擇。
 *
 * @param id          類型代號，例如 time-series（寫入 doc_table.table_type）
 * @param name        顯示名稱
 * @param description 說明（給人看，也是 Jev 選項的判準）
 * @param rowPattern  列標籤的正規表示式：多數列標籤符合即判為此類型；null 表示不用此規則
 * @param rowKeywords 列標籤關鍵字：多數列標籤含任一關鍵字即判為此類型
 * @param headerPattern 欄標籤的正規表示式：多數欄標籤符合即判為此類型（例如欄為年度的指標趨勢表）；null 表示不用
 */
public record TableType(String id, String name, String description, String rowPattern, List<String> rowKeywords,
                        String headerPattern) {

    public TableType {
        rowKeywords = rowKeywords == null ? List.of() : List.copyOf(rowKeywords);
    }
}
