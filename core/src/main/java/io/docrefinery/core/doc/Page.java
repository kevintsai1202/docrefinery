package io.docrefinery.core.doc;

import java.util.List;

/**
 * 文件中的一頁。
 *
 * @param pageNo 頁碼，從 1 起算
 * @param width  頁寬（點）；引擎未提供時為 null（例如 MinerU content_list）
 * @param height 頁高（點）；引擎未提供時為 null
 * @param blocks 本頁區塊，依閱讀順序排列
 * @param layout 分欄版面（1.4 版新增）；單欄或未偵測時為 null
 */
public record Page(int pageNo, Double width, Double height, List<Block> blocks, ColumnLayout layout) {

    public Page {
        if (pageNo < 1) {
            throw new IllegalArgumentException("頁碼從 1 起算：" + pageNo);
        }
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
    }

    /** 沒有分欄資訊的頁（1.3 以前的建構方式）。 */
    public Page(int pageNo, Double width, Double height, List<Block> blocks) {
        this(pageNo, width, height, blocks, null);
    }

    /** 換區塊（分欄資訊保留）。 */
    public Page withBlocks(List<Block> newBlocks) {
        return new Page(pageNo, width, height, newBlocks, layout);
    }

    /** 換分欄資訊。 */
    public Page withLayout(ColumnLayout newLayout) {
        return new Page(pageNo, width, height, blocks, newLayout);
    }
}
