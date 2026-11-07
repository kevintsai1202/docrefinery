package io.docrefinery.llm.audit;

import java.util.UUID;

/**
 * 稽核紀錄 correlation_id 的格式：「種類:id」。同一欄會放不同種類的 id，加前綴才查得清楚，
 * 例如 {@code WHERE correlation_id = 'document:…'} 或 {@code LIKE 'parsed:%'}。
 */
public final class CorrelationIds {

    private CorrelationIds() {
    }

    /** 文件（一次上傳）；議題歸類、文件摘要等以文件為單位的呼叫用。 */
    public static String document(UUID id) {
        return "document:" + id;
    }

    /** 解析結果（同內容的上傳共用）；建索引的向量化用。 */
    public static String parsed(UUID id) {
        return "parsed:" + id;
    }

    /** 專案；AI 建議議題用。 */
    public static String project(UUID id) {
        return "project:" + id;
    }
}
