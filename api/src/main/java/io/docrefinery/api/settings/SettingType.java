package io.docrefinery.api.settings;

/**
 * 設定值型別（決定解析與檢查方式）。
 */
public enum SettingType {
    INT, DOUBLE, BOOLEAN, DURATION, DATA_SIZE, STRING_LIST, ENUM,
    /** 結構化設定（JSON 文字，例如表格規則），設定頁以多行文字框編輯。 */
    JSON
}
