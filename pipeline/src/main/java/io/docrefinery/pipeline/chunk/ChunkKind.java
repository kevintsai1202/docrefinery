package io.docrefinery.pipeline.chunk;

/**
 * 切塊類型。
 */
public enum ChunkKind {
    /** 標題下的段落、清單等正文。 */
    TEXT,
    /** 單一表格（含表名與附註）。 */
    TABLE,
    /** 有圖說的圖片（以圖說文字檢索）。 */
    IMAGE
}
