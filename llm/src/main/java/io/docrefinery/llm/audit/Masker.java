package io.docrefinery.llm.audit;

/**
 * 出境前的文字遮罩規則。所有送往雲端 AI 的文字都先經過它。
 */
@FunctionalInterface
public interface Masker {

    /**
     * 回傳遮罩後的文字；輸入為 null 時回傳 null。
     */
    String mask(String text);
}
