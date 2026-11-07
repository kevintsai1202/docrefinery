package io.docrefinery.storage.chunk;

import java.util.UUID;

/**
 * 領到的待歸類文件。
 *
 * @param documentId       文件 id
 * @param projectId        所屬專案（議題清單來源）
 * @param parsedDocumentId 解析結果 id（切塊來源）
 */
public record ClassifyClaim(UUID documentId, UUID projectId, UUID parsedDocumentId) {
}
