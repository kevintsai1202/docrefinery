package io.docrefinery.llm.jev;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Jev 問題（System One 的判斷原語）。問題 ID 不會送給模型，所以 instructions 要寫完整語意。
 */
public sealed interface JevQuestion {

    /** 轉成 API 請求中 questions.&lt;id&gt; 的 JSON 物件。 */
    Map<String, Object> toRequest();

    /**
     * 單選：從定義好的選項中選一個。
     *
     * @param instructions 判斷說明
     * @param criteria     選項名稱 → 選項定義（最多 255 個；需要時含「其他」）
     */
    record Choice(String instructions, Map<String, String> criteria) implements JevQuestion {
        @Override
        public Map<String, Object> toRequest() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "choice");
            m.put("instructions", instructions);
            m.put("criteria", criteria);
            return m;
        }
    }

    /**
     * 是非：條件成立的機率。
     *
     * @param instructions  判斷說明
     * @param trueCriterion 「是」的定義，可為 null
     * @param falseCriterion 「否」的定義，可為 null
     */
    record Noul(String instructions, String trueCriterion, String falseCriterion) implements JevQuestion {
        @Override
        public Map<String, Object> toRequest() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "noul");
            m.put("instructions", instructions);
            if (trueCriterion != null || falseCriterion != null) {
                Map<String, String> c = new LinkedHashMap<>();
                if (trueCriterion != null) {
                    c.put("true", trueCriterion);
                }
                if (falseCriterion != null) {
                    c.put("false", falseCriterion);
                }
                m.put("criteria", c);
            }
            return m;
        }
    }
}
