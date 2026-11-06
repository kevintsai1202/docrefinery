package io.docrefinery.adapters.mineru;

import io.docrefinery.core.doc.TableCell;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/**
 * 把 HTML 表格還原成儲存格結構（含 rowspan / colspan）。MinerU 的表格以 HTML 字串回傳。
 */
final class HtmlTableParser {

    /**
     * 解析結果。
     *
     * @param numRows 列數
     * @param numCols 欄數
     * @param cells   儲存格
     */
    record Result(int numRows, int numCols, List<TableCell> cells) {
    }

    private HtmlTableParser() {
    }

    /**
     * 解析第一個 {@code <table>}。採標準的「占位表」演算法：逐列放置儲存格，
     * 跳過已被上方 rowspan 占住的位置，因此合併儲存格的欄位置能正確對齊。
     *
     * @param html HTML 片段；沒有表格時回傳 0x0
     */
    static Result parse(String html) {
        if (html == null || html.isBlank()) {
            return new Result(0, 0, List.of());
        }
        Element table = Jsoup.parseBodyFragment(html).selectFirst("table");
        if (table == null) {
            return new Result(0, 0, List.of());
        }

        /** 已被占用的位置，以 "列,欄" 表示。 */
        Set<String> occupied = new HashSet<>();
        List<TableCell> cells = new ArrayList<>();
        int numRows = 0;
        int numCols = 0;
        int r = 0;
        // 只取屬於本表的列，不含巢狀表格的列
        for (Element tr : table.select("tr")) {
            if (tr.closest("table") != table) {
                continue;
            }
            int c = 0;
            for (Element cell : tr.children()) {
                if (!cell.is("td, th")) {
                    continue;
                }
                while (occupied.contains(r + "," + c)) {
                    c++;
                }
                int rowSpan = span(cell.attr("rowspan"));
                int colSpan = span(cell.attr("colspan"));
                for (int dr = 0; dr < rowSpan; dr++) {
                    for (int dc = 0; dc < colSpan; dc++) {
                        occupied.add((r + dr) + "," + (c + dc));
                    }
                }
                cells.add(new TableCell(r, c, rowSpan, colSpan, cell.text(), cell.is("th"), false));
                numRows = Math.max(numRows, r + rowSpan);
                numCols = Math.max(numCols, c + colSpan);
                c += colSpan;
            }
            r++;
            numRows = Math.max(numRows, r);
        }
        return new Result(numRows, numCols, cells);
    }

    /** 解析 span 屬性，非法或缺漏視為 1。 */
    private static int span(String value) {
        try {
            return Math.max(1, Integer.parseInt(value.strip()));
        } catch (NumberFormatException e) {
            return 1;
        }
    }
}
