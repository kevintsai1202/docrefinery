package io.docrefinery.storage.table;

import java.util.UUID;

/**
 * 領取到的待表格入庫文件。
 *
 * @param documentId 文件 id
 * @param projectId  專案 id
 * @param domain     專案的領域代號（可為 null）
 * @param parsedId   解析結果 id（parsed_document）
 */
public record TableClaim(UUID documentId, UUID projectId, String domain, UUID parsedId) {
}
