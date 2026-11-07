package io.docrefinery.storage.chunk;

import java.util.List;
import java.util.UUID;

/**
 * 已入庫的切塊（不含向量），供議題歸類讀取。
 *
 * @param id          切塊 id
 * @param ordinal     文件內序號
 * @param kind        TEXT／TABLE／IMAGE
 * @param content     內容
 * @param headingPath 標題路徑
 * @param pageFrom    起始頁
 */
public record StoredChunk(UUID id, int ordinal, String kind, String content, List<String> headingPath, int pageFrom) {
}
