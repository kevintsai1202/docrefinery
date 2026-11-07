package io.docrefinery.pipeline.search;

/**
 * 多層檢索的一筆結果。
 *
 * @param result    雙軌命中（含溯源與軌道）
 * @param tier      來自哪一層
 * @param relevance Jev 判斷的相關機率；未重排（關閉或超出重排筆數）為 null
 */
public record TieredResult(SearchResult result, Tier tier, Double relevance) {
}
