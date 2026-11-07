package io.docrefinery.storage.table;

import java.util.List;
import java.util.UUID;

/**
 * 單一表格的完整詮釋資料與所屬文件資訊（供檢視器與表格編輯器使用）。
 *
 * @param id                 表格 id
 * @param documentId         所屬文件 id
 * @param parsedId           所屬解析結果 id
 * @param projectId          所屬專案 id
 * @param sourceName         所屬文件檔名
 * @param ordinal            文件內的表格序號（0 起）
 * @param pageNo             所在頁碼（1 起）
 * @param blockId            引擎原始區塊 id
 * @param title              表格標題（表名）
 * @param unit               表格單位
 * @param tableType          表格版面類型代號
 * @param typeSource         版面類型來源（RULE / JEV / NONE / HUMAN）
 * @param typeConfidence     版面類型信心分數
 * @param categoryCode       對齊後的專案表格種類代碼
 * @param categorySource     表格種類來源
 * @param categoryConfidence 表格種類信心分數
 * @param headerRows         標題列數
 * @param labelCols          標籤欄數
 * @param factCount          事實總筆數
 * @param invalidCount       驗證未過的筆數
 * @param issues             表格層級問題清單
 * @param alignIssues        對齊階段問題清單
 * @param needsReview        是否待人工確認
 */
public record TableDetail(
        UUID id,
        UUID documentId,
        UUID parsedId,
        UUID projectId,
        String sourceName,
        int ordinal,
        int pageNo,
        String blockId,
        String title,
        String unit,
        String tableType,
        String typeSource,
        double typeConfidence,
        String categoryCode,
        String categorySource,
        Double categoryConfidence,
        int headerRows,
        int labelCols,
        int factCount,
        int invalidCount,
        List<String> issues,
        List<String> alignIssues,
        boolean needsReview) {
}
