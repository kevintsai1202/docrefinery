package io.docrefinery.storage.chunk;

import java.util.List;
import java.util.UUID;

/**
 * 檢索範圍。由窄到寬：專案＋議題 → 專案 → 租戶全庫。
 *
 * @param tenantId  租戶
 * @param projectId 專案；null 表示全庫
 * @param topics    議題（依該文件的歸類結果篩選）；null 或空表示不限議題
 */
public record SearchScope(String tenantId, UUID projectId, List<String> topics) {

    public SearchScope {
        topics = topics == null ? List.of() : List.copyOf(topics);
        if (!topics.isEmpty() && projectId == null) {
            throw new IllegalArgumentException("依議題篩選須指定專案（議題清單屬於專案）");
        }
    }

    /** 租戶全庫。 */
    public static SearchScope tenant(String tenantId) {
        return new SearchScope(tenantId, null, List.of());
    }

    /** 單一專案。 */
    public static SearchScope project(String tenantId, UUID projectId) {
        return new SearchScope(tenantId, projectId, List.of());
    }

    /** 專案內指定議題。 */
    public static SearchScope topics(String tenantId, UUID projectId, List<String> topics) {
        return new SearchScope(tenantId, projectId, topics);
    }
}
