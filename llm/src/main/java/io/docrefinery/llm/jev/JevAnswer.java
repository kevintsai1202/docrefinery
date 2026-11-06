package io.docrefinery.llm.jev;

import java.util.Map;

/**
 * Jev 的回答。
 */
public sealed interface JevAnswer {

    /**
     * 單選結果。
     *
     * @param choice        選中的選項名稱
     * @param confidence    分布集中度（不是整體正確率）
     * @param probabilities 各選項機率
     */
    record Choice(String choice, double confidence, Map<String, Double> probabilities) implements JevAnswer {
    }

    /**
     * 是非結果。
     *
     * @param probability 「是」的機率；接近 0.5 代表是／否機率相近，不是「中等程度」
     */
    record Noul(double probability) implements JevAnswer {
    }
}
