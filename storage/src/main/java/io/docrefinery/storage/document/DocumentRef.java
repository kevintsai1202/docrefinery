package io.docrefinery.storage.document;

import java.util.UUID;

/**
 * 文件與其解析結果的對應。
 *
 * @param documentId       文件 id（對外）
 * @param projectId        所屬專案
 * @param taskId           解析任務
 * @param parsedDocumentId 解析結果 id；尚未解析完成為 null
 */
public record DocumentRef(UUID documentId, UUID projectId, UUID taskId, UUID parsedDocumentId) {
}
