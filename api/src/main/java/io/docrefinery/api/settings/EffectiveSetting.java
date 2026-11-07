package io.docrefinery.api.settings;

import java.util.List;

/**
 * 某範圍內一個設定的生效值與說明（設定頁顯示用）。
 *
 * @param key                設定鍵
 * @param group              分組（歸類、檢索、摘要、切塊、AI 呼叫、上傳、背景處理）
 * @param label              名稱
 * @param description        說明
 * @param effect             何時生效（例如「立即」「重建索引後」）
 * @param type               型別
 * @param value              生效值（字串）
 * @param defaultValue       設定檔預設值
 * @param source             生效值來源
 * @param projectOverridable 是否可依專案覆寫
 * @param min                下限（數值型），可為 null
 * @param max                上限（數值型），可為 null
 * @param options            可選值（ENUM），其他型別為空
 */
public record EffectiveSetting(String key, String group, String label, String description, String effect,
        SettingType type, String value, String defaultValue, SettingSource source, boolean projectOverridable,
        Double min, Double max, List<String> options) {
}
