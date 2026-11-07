package io.docrefinery.pipeline.summary;

/**
 * 摘要參數。
 *
 * @param maxInputChars         單次摘要的輸入字數上限；超過就分組摘要再合成（map-reduce）
 * @param maxPoints             每個議題最多幾個重點
 * @param maxSourceCharsSupport 支持檢查時，每個重點送給 Jev 的來源內容字數上限
 * @param supportThreshold      Jev 判斷「由來源支持」的機率低於此值的重點標記待審
 */
public record SummaryOptions(int maxInputChars, int maxPoints, int maxSourceCharsSupport, double supportThreshold) {
}
