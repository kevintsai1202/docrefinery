package io.docrefinery.core.doc;

import java.util.List;

/**
 * 文件中的一頁。
 *
 * @param pageNo 頁碼，從 1 起算
 * @param width  頁寬（點）；引擎未提供時為 null（例如 MinerU content_list）
 * @param height 頁高（點）；引擎未提供時為 null
 * @param blocks 本頁區塊，依閱讀順序排列
 */
public record Page(int pageNo, Double width, Double height, List<Block> blocks) {

    public Page {
        if (pageNo < 1) {
            throw new IllegalArgumentException("頁碼從 1 起算：" + pageNo);
        }
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
    }
}
