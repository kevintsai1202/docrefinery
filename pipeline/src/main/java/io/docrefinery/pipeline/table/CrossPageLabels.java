package io.docrefinery.pipeline.table;

import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 跨頁對開大表的右半頁補列標籤（P2-1 水平跨頁）：政府統計年報常把一張表分在左右兩頁，
 * 左頁有列標籤（年度、縣市）＋前半欄位，右頁只有後半欄位、沒有列標籤。
 *
 * <p>在格線層級修補：把左頁的標籤欄依資料列對齊後加到右頁每一列前面，再交給正規化。
 * 這樣右頁的合併列（「232 243」兩年擠在一格）也能靠左頁的「１１３年 １１４年」拆開。
 *
 * <p>兩頁資料列數可能差一列（引擎少讀或多讀），多出的那一列位置以「合併列位置一致」推斷：
 * 左頁標籤有兩個年份的列，右頁對應列的格子應該也比同欄其他格多一組數字。只補對應確定的列，
 * 不確定的列留白待審；完全對不上就不修。
 */
public final class CrossPageLabels {

    /** 兩頁資料列數最多可以差幾列。 */
    private static final int MAX_ROW_DIFF = 1;

    private CrossPageLabels() {
    }

    /**
     * 修補結果。
     *
     * @param table      補上標籤欄的右頁表格
     * @param mapped     補上標籤的資料列數
     * @param unresolved 無法確定對應、未補標籤的資料列數
     */
    public record Repaired(TableBlock table, int mapped, int unresolved) {
    }

    /**
     * 嘗試修補。
     *
     * @param left            左頁表格
     * @param leftHeaderRows  左頁標題列數
     * @param leftLabelCols   左頁標籤欄數（須 ≥ 1）
     * @param right           右頁表格（沒有標籤欄）
     * @param rightHeaderRows 右頁標題列數
     * @return 修補後的表格；列數差太多或沒有任何一致的對應時為 null
     */
    public static Repaired repair(TableBlock left, int leftHeaderRows, int leftLabelCols, TableBlock right,
                                  int rightHeaderRows) {
        String[][] a = left.grid();
        String[][] b = right.grid();
        int aRows = a.length - leftHeaderRows;
        int bRows = b.length - rightHeaderRows;
        if (leftLabelCols < 1 || aRows <= 0 || bRows <= 0 || Math.abs(aRows - bRows) > MAX_ROW_DIFF) {
            return null;
        }
        int copyCols = leftLabelCols + (yearColumn(a, leftHeaderRows, leftLabelCols) ? 1 : 0);
        int[] map = mapping(a, leftHeaderRows, copyCols, aRows, b, rightHeaderRows, bRows);
        if (map == null) {
            return null;
        }
        List<TableCell> cells = new ArrayList<>();
        for (TableCell c : right.cells()) {
            cells.add(new TableCell(c.row(), c.col() + copyCols, c.rowSpan(), c.colSpan(), c.text(),
                    c.columnHeader(), c.rowHeader()));
        }
        int mapped = 0;
        for (int j = 0; j < bRows; j++) {
            if (map[j] < 0) {
                continue;
            }
            mapped++;
            int ai = leftHeaderRows + map[j];
            for (int c = 0; c < copyCols && c < a[ai].length; c++) {
                String label = a[ai][c] == null ? "" : a[ai][c];
                if (!label.isBlank()) {
                    cells.add(new TableCell(rightHeaderRows + j, c, 1, 1, label, false, true));
                }
            }
        }
        if (mapped == 0) {
            return null;
        }
        TableBlock repaired = new TableBlock(right.id(), right.pageNo(), right.bbox(), right.furniture(),
                right.numRows(), right.numCols() + copyCols, cells, right.caption(), null);
        return new Repaired(repaired, mapped, bRows - mapped);
    }

    /** 標籤欄後緊接的欄多數是西元年（「６９年 | 1980」）：一起當標籤帶過去。 */
    private static boolean yearColumn(String[][] a, int header, int labelCols) {
        int years = 0;
        int nonEmpty = 0;
        for (int r = header; r < a.length; r++) {
            if (labelCols >= a[r].length) {
                return false;
            }
            String v = a[r][labelCols] == null ? "" : a[r][labelCols].strip();
            if (!v.isEmpty()) {
                nonEmpty++;
                if (TableNumbers.isYearOnly(v)) {
                    years++;
                }
            }
        }
        return nonEmpty > 0 && years * 2 > nonEmpty;
    }

    /**
     * 右頁每個資料列對到左頁哪一列（-1 表示無法確定）。
     * 列數相同：逐列對應，但合併列必須兩邊一致，否則不修。
     * 差一列：多出的那一列可能在任何位置（插入點 k）；保留所有「合併列兩邊都對得上」的 k，
     * 只對各 k 下對應一致的列補標籤，其餘留白待審。沒有任何可行的 k 回傳 null。
     */
    static int[] mapping(String[][] a, int aHeader, int aLabelCols, int aRows, String[][] b, int bHeader, int bRows) {
        boolean[] aMerged = new boolean[aRows];
        for (int i = 0; i < aRows; i++) {
            String[] row = a[aHeader + i];
            String label = String.join(" ", Arrays.copyOfRange(row, 0, Math.min(aLabelCols, row.length)));
            aMerged[i] = TableNumbers.yearCount(label) >= 2;
        }
        int[] medians = tokenMedians(b, bHeader);
        boolean[] bMerged = new boolean[bRows];
        for (int j = 0; j < bRows; j++) {
            bMerged[j] = looksMerged(b[bHeader + j], medians);
        }
        int diff = aRows - bRows;
        List<int[]> candidates = new ArrayList<>();
        int kMax = diff == 0 ? 0 : (diff > 0 ? bRows : bRows - 1);
        for (int k = 0; k <= kMax; k++) {
            int[] f = new int[bRows];
            for (int j = 0; j < bRows; j++) {
                if (diff == 0) {
                    f[j] = j;
                } else if (diff > 0) {
                    // 左頁多一列（左頁第 k 列在右頁沒有）
                    f[j] = j < k ? j : j + 1;
                } else {
                    // 右頁多一列（右頁第 k 列在左頁沒有）
                    f[j] = j < k ? j : (j == k ? -1 : j - 1);
                }
            }
            if (consistent(f, aMerged, bMerged)) {
                candidates.add(f);
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        // 第二層證據：左頁某格等於右頁同列兩格之和（「合計 948 = 679 + 269」）的列數；只留最高分的候選
        if (candidates.size() > 1) {
            int best = -1;
            List<int[]> top = new ArrayList<>();
            for (int[] f : candidates) {
                int score = sumMatches(f, a, aHeader, aLabelCols, b, bHeader);
                if (score > best) {
                    best = score;
                    top.clear();
                }
                if (score == best) {
                    top.add(f);
                }
            }
            if (best > 0) {
                candidates = top;
            }
        }
        int[] out = new int[bRows];
        for (int j = 0; j < bRows; j++) {
            int v = candidates.getFirst()[j];
            for (int[] f : candidates) {
                if (f[j] != v) {
                    v = -1;
                    break;
                }
            }
            out[j] = v;
        }
        return out;
    }

    /** 對應 f 下，左頁某個數值等於右頁同列兩個數值之和（容許 0.6 的四捨五入誤差）的列數。 */
    static int sumMatches(int[] f, String[][] a, int aHeader, int aLabelCols, String[][] b, int bHeader) {
        int matches = 0;
        for (int j = 0; j < f.length; j++) {
            if (f[j] < 0) {
                continue;
            }
            List<java.math.BigDecimal> left = numbers(a[aHeader + f[j]], aLabelCols);
            List<java.math.BigDecimal> right = numbers(b[bHeader + j], 0);
            boolean hit = false;
            for (int x = 0; x < right.size() && !hit; x++) {
                for (int y = x + 1; y < right.size() && !hit; y++) {
                    java.math.BigDecimal sum = right.get(x).add(right.get(y));
                    if (sum.signum() == 0) {
                        continue;
                    }
                    for (java.math.BigDecimal v : left) {
                        if (v.subtract(sum).abs().compareTo(new java.math.BigDecimal("0.6")) <= 0) {
                            hit = true;
                            break;
                        }
                    }
                }
            }
            if (hit) {
                matches++;
            }
        }
        return matches;
    }

    /** 一列中可解析為單一數值的格（跳過前 skip 欄）。 */
    private static List<java.math.BigDecimal> numbers(String[] row, int skip) {
        List<java.math.BigDecimal> out = new ArrayList<>();
        for (int c = skip; c < row.length; c++) {
            java.math.BigDecimal v = row[c] == null ? null : TableNumbers.parse(row[c]);
            if (v != null) {
                out.add(v);
            }
        }
        return out;
    }

    /** 對應 f 下，左右兩邊的合併列一一對得上（左頁合併列對到的右頁列也像合併列，反之亦然）。 */
    private static boolean consistent(int[] f, boolean[] aMerged, boolean[] bMerged) {
        java.util.Set<Integer> covered = new java.util.HashSet<>();
        for (int j = 0; j < f.length; j++) {
            if (f[j] < 0) {
                if (bMerged[j]) {
                    return false;
                }
                continue;
            }
            covered.add(f[j]);
            if (aMerged[f[j]] != bMerged[j]) {
                return false;
            }
        }
        // 左頁沒有對到的那一列若是合併列，右頁應該有對應：不允許
        for (int i = 0; i < aMerged.length; i++) {
            if (aMerged[i] && !covered.contains(i)) {
                return false;
            }
        }
        return true;
    }

    /** 一列中過半的非空格，空白分隔的片段數多於該欄的中位數（兩年的數字擠在一格）。 */
    private static boolean looksMerged(String[] row, int[] medians) {
        int nonEmpty = 0;
        int more = 0;
        for (int c = 0; c < row.length; c++) {
            String s = row[c] == null ? "" : row[c].strip();
            if (s.isEmpty()) {
                continue;
            }
            nonEmpty++;
            if (tokens(s) > medians[c]) {
                more++;
            }
        }
        return nonEmpty > 0 && more * 2 > nonEmpty;
    }

    /** 各欄資料列的片段數中位數。 */
    private static int[] tokenMedians(String[][] b, int bHeader) {
        int cols = b.length == 0 ? 0 : b[0].length;
        int[] out = new int[cols];
        for (int c = 0; c < cols; c++) {
            List<Integer> counts = new ArrayList<>();
            for (int r = bHeader; r < b.length; r++) {
                String s = b[r][c] == null ? "" : b[r][c].strip();
                if (!s.isEmpty()) {
                    counts.add(tokens(s));
                }
            }
            counts.sort(Integer::compare);
            out[c] = counts.isEmpty() ? 0 : counts.get(counts.size() / 2);
        }
        return out;
    }

    private static int tokens(String s) {
        return TableNumbers.halfWidth(s).split("\\s+").length;
    }
}
