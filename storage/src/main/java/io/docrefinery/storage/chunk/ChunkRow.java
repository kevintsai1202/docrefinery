package io.docrefinery.storage.chunk;

import java.util.List;

/**
 * 要寫入 document_chunk 的一列（storage 不相依 pipeline，以基本型別表示切塊）。
 *
 * @param ordinal     文件內序號
 * @param kind        TEXT／TABLE／IMAGE
 * @param content     切塊內容
 * @param headingPath 標題路徑
 * @param pageFrom    起始頁
 * @param pageTo      結束頁
 * @param blockIds    涵蓋的 Block id
 * @param embedding   向量，維度須為 {@link DocumentChunkStore#DIMENSIONS}
 */
public record ChunkRow(int ordinal, String kind, String content, List<String> headingPath, int pageFrom, int pageTo,
        List<String> blockIds, float[] embedding) {
}
