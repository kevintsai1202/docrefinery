package io.docrefinery.pipeline.digest;

/**
 * 章節與文件摘要的選項（設定頁 digest.*）。
 *
 * @param sectionDepth      章節分組深度：取標題路徑前幾層當章節（1＝只看最上層標題）
 * @param maxInputChars     單次送 LLM 的字數上限；超過就分段摘要再合成
 * @param minSourceChars    原文不超過此字數的章節不呼叫 LLM，直接以原文當摘要（省成本）
 * @param concurrency       同時摘要的章節數
 * @param qualityCheck      是否以 Jev 檢查摘要品質（有依據、涵蓋主要結論）
 * @param supportThreshold  「有原文依據」機率低於此值為不合格
 * @param coverageThreshold 「涵蓋主要結論」機率低於此值為不合格
 * @param maxJudgeChars     送 Jev 檢查的原文字數上限（超過截斷）
 * @param rewrite           不合格時是否重寫一次
 */
public record DigestOptions(int sectionDepth, int maxInputChars, int minSourceChars, int concurrency,
                            boolean qualityCheck, double supportThreshold, double coverageThreshold, int maxJudgeChars,
                            boolean rewrite) {

    public DigestOptions {
        if (sectionDepth < 1 || maxInputChars < 1 || minSourceChars < 0 || concurrency < 1 || maxJudgeChars < 1) {
            throw new IllegalArgumentException("摘要選項不合法");
        }
    }

    /** 不做品質檢查的選項。 */
    public DigestOptions(int sectionDepth, int maxInputChars, int minSourceChars, int concurrency) {
        this(sectionDepth, maxInputChars, minSourceChars, concurrency, false, 0.5, 0.5, 8000, false);
    }
}
