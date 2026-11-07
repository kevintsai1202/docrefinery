package io.docrefinery.storage.chunk;

import java.util.List;
import java.util.UUID;

/**
 * 檢索命中的切塊（含溯源資訊）。
 *
 * @param id               切塊 id
 * @param parsedDocumentId 所屬解析結果
 * @param sourceName  原始檔名
 * @param ordinal     文件內序號
 * @param kind        類型
 * @param content     內容
 * @param headingPath 標題路徑
 * @param pageFrom    起始頁
 * @param pageTo      結束頁
 * @param blockIds    Block id
 * @param score       向量軌道為餘弦相似度（1 − 距離）；關鍵字軌道為 trigram 相似度（兩者尺度不同，不可互比）
 * @param documentId  命中所屬的文件（一次上傳）
 * @param projectId   該文件的專案（全庫結果用來標示「來自其他專案」）
 */
public record ChunkHit(UUID id, UUID parsedDocumentId, String sourceName, int ordinal, String kind, String content,
        List<String> headingPath, int pageFrom, int pageTo, List<String> blockIds, double score, UUID documentId,
        UUID projectId) {
}
