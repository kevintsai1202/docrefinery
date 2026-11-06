package io.docrefinery.api.document;

import io.docrefinery.core.doc.ParseIssue;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 解析結果摘要（不含正文），供檢視工具顯示標頭與各頁解析問題。
 *
 * @param id               文件 id（上傳時取得，對外使用）
 * @param parsedDocumentId 解析結果 id（同內容的多次上傳共用）
 * @param sourceName    原始檔名
 * @param sourceSha256  原始檔雜湊
 * @param engine        解析引擎
 * @param engineVersion 引擎版本
 * @param schemaVersion UnifiedDoc 結構版本
 * @param pageCount     頁數
 * @param issues        引擎回報的非致命問題
 * @param createdAt     解析完成時間
 */
public record DocumentSummary(
        UUID id,
        UUID parsedDocumentId,
        String sourceName,
        String sourceSha256,
        String engine,
        String engineVersion,
        String schemaVersion,
        int pageCount,
        List<ParseIssue> issues,
        Instant createdAt) {
}
