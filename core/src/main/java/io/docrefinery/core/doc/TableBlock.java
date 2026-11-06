package io.docrefinery.core.doc;

import java.util.Arrays;
import java.util.List;

/**
 * 原始表格區塊（raw table）：保留引擎辨識出的儲存格結構，尚未經行業規則清洗。
 *
 * @param id        引擎原始參照
 * @param pageNo    頁碼（1 起）；跨頁表格以起始頁為準
 * @param bbox      版面框，可為 null
 * @param furniture 是否為裝飾內容
 * @param numRows   列數
 * @param numCols   欄數
 * @param cells     儲存格，合併儲存格只出現一次
 * @param caption   表格標題（表名），沒有則為 null
 * @param html      引擎原始的 HTML 表格（MinerU 提供），沒有則為 null；供除錯與重新解析
 */
public record TableBlock(
        String id,
        int pageNo,
        BBox bbox,
        boolean furniture,
        int numRows,
        int numCols,
        List<TableCell> cells,
        String caption,
        String html) implements Block {

    public TableBlock {
        cells = cells == null ? List.of() : List.copyOf(cells);
    }

    /**
     * 展開成二維字串陣列：合併儲存格的文字會填滿其涵蓋的每一格，未覆蓋的位置為空字串。
     * 下游的欄位對齊、分類可直接以 [列][欄] 取值。
     */
    public String[][] grid() {
        String[][] grid = new String[numRows][numCols];
        for (String[] row : grid) {
            Arrays.fill(row, "");
        }
        for (TableCell cell : cells) {
            for (int r = cell.row(); r < Math.min(cell.row() + cell.rowSpan(), numRows); r++) {
                for (int c = cell.col(); c < Math.min(cell.col() + cell.colSpan(), numCols); c++) {
                    grid[r][c] = cell.text();
                }
            }
        }
        return grid;
    }
}
