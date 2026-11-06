package io.docrefinery.pipeline.search;

import io.docrefinery.storage.chunk.ChunkHit;

/**
 * 雙軌檢索的一筆結果。
 *
 * @param hit        命中的切塊（含溯源）
 * @param vectorHit  向量軌道是否命中
 * @param keywordHit 關鍵字軌道是否命中
 */
public record SearchResult(ChunkHit hit, boolean vectorHit, boolean keywordHit) {
}
