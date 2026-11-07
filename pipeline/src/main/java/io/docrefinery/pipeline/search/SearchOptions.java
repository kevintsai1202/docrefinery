package io.docrefinery.pipeline.search;

/**
 * 多層檢索參數。
 *
 * @param minHits          累計命中至少幾筆才算足夠（不足就往下一層）
 * @param minScore         累計結果中最高的向量相似度至少多少才算足夠（只看向量軌道，關鍵字分數尺度不同）
 * @param rerank           是否以 Jev 重排（需有 Jev）
 * @param rerankCandidates 送重排的筆數上限（每筆一次 Jev 呼叫）
 */
public record SearchOptions(int minHits, double minScore, boolean rerank, int rerankCandidates) {
}
