package io.docrefinery.storage.schema;

import java.util.List;

/**
 * 專案的一種表格種類。
 *
 * @param code               穩定代碼（英數與連字號）
 * @param name               顯示名稱
 * @param description        說明（也是 Jev 選項的判準）
 * @param keywords           表名或標籤含這些關鍵字即歸到此種類
 * @param expectedDimensions 預期的維度代碼
 * @param source             TEMPLATE／USER／AI
 */
public record CategoryRow(String code, String name, String description, List<String> keywords,
                          List<String> expectedDimensions, String source) {

    public CategoryRow {
        keywords = keywords == null ? List.of() : List.copyOf(keywords);
        expectedDimensions = expectedDimensions == null ? List.of() : List.copyOf(expectedDimensions);
    }
}
