package io.docrefinery.storage.table;

import java.util.List;

/**
 * 要寫入 doc_table 的表格與其事實。
 *
 * @param pageNo         頁碼
 * @param blockId        引擎區塊 id
 * @param bboxJson       版面框 JSON（可為 null）
 * @param title          表名
 * @param unit           表格單位
 * @param tableType      類型代號（可為 null）
 * @param typeSource     RULE／JEV／NONE
 * @param typeConfidence 分類信心
 * @param headerRows     標題列數
 * @param labelCols      標籤欄數
 * @param issues         表格層級問題
 * @param needsReview    是否待人工確認
 * @param facts          事實
 */
public record TableRow(int pageNo, String blockId, String bboxJson, String title, String unit, String tableType,
                       String typeSource, double typeConfidence, int headerRows, int labelCols, List<String> issues,
                       boolean needsReview, List<FactRow> facts) {
}
