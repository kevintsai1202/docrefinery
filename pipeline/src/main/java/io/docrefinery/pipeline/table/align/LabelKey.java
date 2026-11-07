package io.docrefinery.pipeline.table.align;

import io.docrefinery.pipeline.table.TableNumbers;
import java.util.regex.Pattern;

/**
 * 標籤正規化成比對鍵：字典與表格標籤都轉成同一種形式再比對。
 * <ul>
 *   <li>全形轉半形，去掉所有空白（引擎常把中文拆開：「性 別」「高 級 中 等」）；</li>
 *   <li>去掉括號內容（單位「(千人)」、英文、說明）與英文字母、標點（「男 Male」「臺北市 Taipei City」）；</li>
 *   <li>年齡區間統一：「15～24歲」「15-24歲」「15至24歲」→「15~24歲」，「65歲及以上」→「65歲以上」。</li>
 * </ul>
 */
public final class LabelKey {

    private static final Pattern PARENS = Pattern.compile("[(（\\[［][^)）\\]］]*[)）\\]］]");
    private static final Pattern NOISE = Pattern.compile("[A-Za-z.,'’:;!?\"/&\\-–—_]+");
    private static final Pattern RANGE = Pattern.compile("(\\d+)\\s*(?:歲)?\\s*[~～\\-－至到]\\s*(\\d+)");

    private LabelKey() {
    }

    /** 正規化；結果可能是空字串（純英文或純標點的標籤）。 */
    public static String of(String label) {
        if (label == null) {
            return "";
        }
        String s = TableNumbers.halfWidth(label);
        s = PARENS.matcher(s).replaceAll("");
        // 先統一年齡區間（「-」會被下一步當成標點去掉）
        s = RANGE.matcher(s).replaceAll("$1~$2");
        s = s.replace("歲及以上", "歲以上").replace("歲及以下", "歲以下");
        s = NOISE.matcher(s).replaceAll("");
        // 「Unit：％」去掉英文後只剩全形冒號與單位
        s = s.replace("：", "");
        return s.replaceAll("\\s+", "");
    }
}
