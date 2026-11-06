package io.docrefinery.core.profile;

import java.util.List;

/**
 * 領域設定（Industry Profile，來自 profiles/*.yaml）。行業差異寫在設定檔，不寫死在程式（架構原則 5）。
 * 目前只含建立專案時需要的欄位；表格分類、欄位對齊等規則之後再加。
 *
 * @param id          領域代號，例如 gov-statistics（專案記錄此值）
 * @param name        顯示名稱
 * @param description 說明，也提供給 AI 產生建議議題
 * @param seedTopics  常見議題，作為 AI 建議的參考
 */
public record DomainProfile(String id, String name, String description, List<TopicDefinition> seedTopics) {

    public DomainProfile {
        seedTopics = seedTopics == null ? List.of() : List.copyOf(seedTopics);
    }
}
