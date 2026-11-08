package io.docrefinery.api.table;

import io.docrefinery.storage.table.TableDetail;
import java.util.ArrayList;
import java.util.List;

/**
 * 待審表格的品質分數（0～100，越高越需要先人工處理），用程式算的客觀指標排序，不依賴 LLM 每次寫法不同的「注意」：
 * <ul>
 *   <li>無效格比例 × 40</li>
 *   <li>缺列名（label_cols = 0）＋20</li>
 *   <li>LLM 重建未通過或失敗（沿用 docling）＋15</li>
 *   <li>表格重點提醒「可能抽取有誤」＋15</li>
 *   <li>其他問題，每項 ＋3，最多 ＋10</li>
 * </ul>
 */
public final class TableReviewScore {

    private TableReviewScore() {
    }

    /**
     * 分數與原因。
     *
     * @param table   表格
     * @param score   分數（0～100）
     * @param reasons 扣分原因（顯示用）
     */
    public record Scored(TableDetail table, int score, List<String> reasons) {
    }

    /**
     * 計算分數。
     *
     * @param table   表格
     * @param hasNote 表格重點是否有「注意：」（LLM 判斷可能抽取有誤）
     */
    public static Scored score(TableDetail table, boolean hasNote) {
        List<String> reasons = new ArrayList<>();
        double s = 0;
        if (table.factCount() > 0 && table.invalidCount() > 0) {
            double ratio = (double) table.invalidCount() / table.factCount();
            s += ratio * 40;
            reasons.add("無效格 " + Math.round(ratio * 100) + "%");
        }
        if (table.labelCols() == 0) {
            s += 20;
            reasons.add("缺列名");
        }
        List<String> issues = table.issues() == null ? List.of() : table.issues();
        boolean llmFailed = issues.stream().anyMatch(i -> i.startsWith("LLM 重建") && (i.contains("未通過")
                || i.contains("失敗") || i.contains("沒有回傳")));
        if (llmFailed) {
            s += 15;
            reasons.add("LLM 重建未通過");
        }
        if (hasNote) {
            s += 15;
            reasons.add("表格重點提醒可能抽取有誤");
        }
        long others = issues.stream().filter(i -> !i.startsWith("LLM 重建") && !i.startsWith("驗證未過的儲存格"))
                .count();
        if (others > 0) {
            s += Math.min(10, others * 3);
            reasons.add("其他問題 " + others + " 項");
        }
        return new Scored(table, (int) Math.min(100, Math.round(s)), reasons);
    }
}
