package io.docrefinery.pipeline.chunk;

import java.util.List;

/**
 * 一個切塊：向量化與檢索的單位。溯源資訊（頁碼 + Block id）跟著切塊走，bbox 由 Block id 回查 UnifiedDoc 取得。
 *
 * @param ordinal     文件內序號，從 0 起
 * @param kind        類型
 * @param content     切塊內容（Markdown；表格為 GFM 或 HTML）
 * @param headingPath 所屬標題路徑，由上而下
 * @param pageFrom    起始頁（1 起）
 * @param pageTo      結束頁；正文切塊不跨頁，與 pageFrom 相同
 * @param blockIds    涵蓋的 Block id（依閱讀順序）；超長段落切成多塊時同一 id 會出現在多個切塊
 */
public record Chunk(int ordinal, ChunkKind kind, String content, List<String> headingPath, int pageFrom, int pageTo,
        List<String> blockIds) {

    public Chunk {
        headingPath = List.copyOf(headingPath);
        blockIds = List.copyOf(blockIds);
    }

    /** 送去向量化的文字：標題路徑在前（提供上下文），內容在後。 */
    public String embeddingText() {
        return headingPath.isEmpty() ? content : String.join(" > ", headingPath) + "\n" + content;
    }
}
