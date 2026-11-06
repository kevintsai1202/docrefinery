package io.docrefinery.pipeline.chunk;

/**
 * 刻意不進切塊的 Block 與原因（例如頁首頁尾、無圖說的圖片）。明列出來，覆蓋率檢查才分得出「略過」與「遺漏」。
 *
 * @param pageNo  頁碼
 * @param blockId Block id
 * @param reason  原因
 */
public record SkippedBlock(int pageNo, String blockId, String reason) {
}
