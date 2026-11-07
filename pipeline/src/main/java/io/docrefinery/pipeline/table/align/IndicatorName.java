package io.docrefinery.pipeline.table.align;

import io.docrefinery.pipeline.table.TableNumbers;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 指標名稱清理（確定性規則，不用模型）：標籤中不是維度值的部分組成指標，但原文常夾雜殘留片段，
 * 影響指標選擇（Jev 判斷）與跨表合併。清掉：
 * <ul>
 *   <li>英文對照（「Average Disposable Income … 平均每戶可支配所得」→「平均每戶可支配所得」）；</li>
 *   <li>單位說明與括號內容（「Unit：％」「單位：人」「(千人)」）——單位另有欄位；</li>
 *   <li>期間片段（「113年」「5月」「7月底」）——期間另有欄位；</li>
 *   <li>彙總字樣（「合計」「小計」「Total」）——彙總另有標記；</li>
 *   <li>中文被拆開的空白（「勞 動 力」→「勞動力」）、項目編號（「(1)」「１、」）、頭尾標點。</li>
 * </ul>
 * 清完是空字串的片段丟掉（例如整段只是「Unit：％」）。
 */
public final class IndicatorName {

    private static final Pattern UNIT_NOTE = Pattern.compile("(?:單\\s*位|Unit)\\s*[:：]\\s*[^\\s\\u4e00-\\u9fff]*");
    private static final Pattern PARENS = Pattern.compile("[(（\\[［][^)）\\]］]*[)）\\]］]");
    private static final Pattern NUMBERING = Pattern.compile("^\\s*(?:\\d+|[一二三四五六七八九十]+)\\s*[、.．]\\s*");
    private static final Pattern LATIN = Pattern.compile("[A-Za-z][A-Za-z.,'’&/\\- ]*");
    private static final Pattern PERIOD = Pattern.compile("\\d{2,4}\\s*年(?:\\s*\\d{1,2}\\s*月(?:底)?)?|(?<!\\d)\\d{1,2}\\s*月(?:底)?");
    private static final Pattern STRAY_NUMBER = Pattern.compile("(?<=\\s|^)\\d+(?=\\s|$)");
    private static final Pattern EDGE = Pattern.compile("^[\\s\\-－/、，,:：;；]+|[\\s\\-－/、，,:：;；]+$");

    private IndicatorName() {
    }

    /**
     * 清理一個標籤片段。
     *
     * @param label  原始標籤
     * @param totals 彙總字樣的正規化鍵（{@link LabelKey}）
     * @param units  單位字（%、千人、元…），只有單位的片段丟掉、名稱結尾黏著的單位去掉
     * @return 清理後的名稱；沒有剩下內容時回傳空字串
     */
    public static String clean(String label, Set<String> totals, Set<String> units) {
        if (label == null || totals.contains(LabelKey.of(label))) {
            // 整段就是彙總字樣（含拆字的「小 計」）
            return "";
        }
        String s = TableNumbers.halfWidth(label);
        s = UNIT_NOTE.matcher(s).replaceAll(" ");
        s = PARENS.matcher(s).replaceAll(" ");
        s = NUMBERING.matcher(s).replaceAll("");
        s = LATIN.matcher(s).replaceAll(" ");
        s = PERIOD.matcher(s).replaceAll(" ");
        s = STRAY_NUMBER.matcher(s).replaceAll(" ");
        // 拿掉彙總字樣（以空白分開的片段）
        StringBuilder kept = new StringBuilder();
        for (String token : s.trim().split("\\s+")) {
            if (!token.isEmpty() && !totals.contains(LabelKey.of(token))) {
                kept.append(token).append(' ');
            }
        }
        s = kept.toString();
        // 中文之間的空白是引擎拆字造成的，全部去掉；中文與數字之間保留一個空白不必要，也去掉
        s = s.replaceAll("\\s+", "");
        s = EDGE.matcher(s).replaceAll("");
        // 只剩單位（「人、%」「萬元」）：單位另有欄位
        if (s.replaceAll("[、,，;；%/]", "").isEmpty() || units.contains(s)
                || java.util.Arrays.stream(s.split("[、,，;；/]")).allMatch(x -> x.isEmpty() || units.contains(x))) {
            return "";
        }
        // 名稱結尾黏著單位字（「平均每戶可支配所得元」）
        for (String u : units) {
            if (!u.isEmpty() && s.length() > u.length() + 1 && s.endsWith(u)) {
                s = s.substring(0, s.length() - u.length());
                break;
            }
        }
        // 只剩彙總字樣（「合計」「小計」）、純符號，或單一個字的碎片（拆字殘留「性」「支」）
        if (totals.contains(LabelKey.of(s)) || s.matches("[%\\p{Punct}]*") || s.codePointCount(0, s.length()) < 2) {
            return "";
        }
        return s;
    }
}
