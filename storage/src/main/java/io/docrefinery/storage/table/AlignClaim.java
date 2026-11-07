package io.docrefinery.storage.table;

import java.util.UUID;

/**
 * 領取到的待對齊文件。
 *
 * @param documentId 文件 id
 * @param projectId  專案 id
 * @param domain     專案領域（可為 null）
 */
public record AlignClaim(UUID documentId, UUID projectId, String domain) {
}
