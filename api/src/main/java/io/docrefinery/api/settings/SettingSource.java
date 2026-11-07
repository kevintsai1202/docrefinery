package io.docrefinery.api.settings;

/**
 * 設定值的來源。
 */
public enum SettingSource {
    /** 設定檔（application.yml／環境變數）預設。 */
    DEFAULT,
    /** 介面設定的全域值。 */
    GLOBAL,
    /** 介面設定的專案覆寫值。 */
    PROJECT
}
