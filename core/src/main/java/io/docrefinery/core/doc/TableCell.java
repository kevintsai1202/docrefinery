package io.docrefinery.core.doc;

/**
 * 表格儲存格。合併儲存格只記一次，以 span 表示範圍。
 *
 * @param row          起始列（0 起）
 * @param col          起始欄（0 起）
 * @param rowSpan      跨列數，至少 1
 * @param colSpan      跨欄數，至少 1
 * @param text         儲存格文字
 * @param columnHeader 是否為欄標題
 * @param rowHeader    是否為列標題
 */
public record TableCell(
        int row,
        int col,
        int rowSpan,
        int colSpan,
        String text,
        boolean columnHeader,
        boolean rowHeader) {

    public TableCell {
        if (row < 0 || col < 0 || rowSpan < 1 || colSpan < 1) {
            throw new IllegalArgumentException(
                    "儲存格位置或跨度不合法：row=%d col=%d rowSpan=%d colSpan=%d".formatted(row, col, rowSpan, colSpan));
        }
        text = text == null ? "" : text;
    }
}
