package io.docrefinery.pipeline.table.summary;

import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.pipeline.digest.DocumentDigester;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * 表格摘要的 highlights：LLM 只根據程式算好的摘要 JSON 寫 3～5 條重點（不碰原始表格，不會編數字），
 * 由 Jev 檢查「每個數字與敘述都能在 JSON 找到依據」。LLM 也負責判斷哪個比較方向有意義、哪張表看起來拆錯。
 */
public class TableHighlighter {

    /** 送 LLM 的 JSON 字數上限（超過截斷；大表的欄、列已在 builder 限量）。 */
    static final int MAX_INPUT_CHARS = 12_000;

    private static final String PROMPT = """
            以下 `summary` 是程式從一張統計表計算出的重點（JSON）：
            - columns：每一欄的總計（total）與各列分組（groups）內的最高（max）、最低（min）。
            - rowsAcrossColumns：每一列跨欄的最高、最低。
            - 標記：change＝增減列或欄；kind＝percent 是比率組、unit 為 %；auxiliary＝樣本數或標準差等輔助統計，
              不是表格的主要數量，不寫進重點。列或組有自己的 unit 時以它為準，不套用表格單位。
            請以繁體中文寫 3 到 5 條重點，每條一行、不要編號：
            1. 先判斷哪個比較方向有意義：欄是同一指標的不同分組（例如年齡、教育程度）時用 columns.groups；
               列是不同項目（例如收入、支出、人數）、欄是分類（例如職業、地區、家庭人數）時用 rowsAcrossColumns；
               混合不同單位或不同項目的比較不要寫。
            2. 寫出總計與最重要的最高、最低、差距，數字照 JSON（不要換算或四捨五入），附單位與期間。
            3. 欄名或列名破碎、數值明顯異常（例如分位編號黏進數值）時，最後加一條「注意：…」說明這張表可能抽取有誤。
            只能使用 JSON 裡的數字與名稱，不要推測。只輸出重點本文。""";

    private final DocumentDigester.Summarize llm;
    /** 可為 null（不檢查）。只讀 support。 */
    private final DocumentDigester.Judge judge;
    /** 有依據的門檻：低於此值標記待審。 */
    private final double supportThreshold;
    private final JsonMapper json = JsonMapper.builder().build();

    public TableHighlighter(DocumentDigester.Summarize llm, DocumentDigester.Judge judge, double supportThreshold) {
        this.llm = llm;
        this.judge = judge;
        this.supportThreshold = supportThreshold;
    }

    /**
     * 回傳加上 highlights、highlightSupport、highlightNeedsReview 的新摘要（不修改輸入）。
     */
    public Map<String, Object> highlight(Map<String, Object> summary) {
        Map<String, Object> input = new LinkedHashMap<>(summary);
        input.remove("highlights");
        input.remove("highlightSupport");
        input.remove("highlightNeedsReview");
        String text = json.writeValueAsString(input);
        if (text.length() > MAX_INPUT_CHARS) {
            text = text.substring(0, MAX_INPUT_CHARS);
        }
        String out = llm.call(ModelRole.SUMMARY, "table-highlights", PROMPT + "\n\n<summary>\n" + text + "\n</summary>");
        List<String> lines = out == null ? List.of() : Arrays.stream(out.strip().split("\\R"))
                .map(l -> l.replaceFirst("^\\s*(?:[-•*]|\\d+[.、)）])\\s*", "").strip()).filter(l -> !l.isEmpty()).toList();
        Map<String, Object> result = new LinkedHashMap<>(summary);
        result.put("highlights", lines);
        if (judge != null && !lines.isEmpty()) {
            // 「注意：」是對抽取品質的判斷，不是 JSON 裡的事實，不納入依據檢查
            List<String> facts = lines.stream().filter(l -> !l.startsWith("注意")).toList();
            double support = facts.isEmpty() ? 1.0 : judge.judge(String.join("\n", facts), text).support();
            result.put("highlightSupport", support);
            result.put("highlightNeedsReview", support < supportThreshold);
        }
        return result;
    }
}
