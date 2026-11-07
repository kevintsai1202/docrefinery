package io.docrefinery.storage.setting;

import java.time.Instant;
import java.util.UUID;

/**
 * 一次設定修改的稽核。
 *
 * @param id        稽核 id（還原用）
 * @param projectId 專案；全域為 null
 * @param key       設定鍵
 * @param oldValue  舊值；原本是預設值為 null
 * @param newValue  新值；重設為預設值時為 null
 * @param actor     修改者
 * @param changedAt 修改時間
 */
public record SettingAudit(UUID id, UUID projectId, String key, String oldValue, String newValue, String actor,
        Instant changedAt) {
}
