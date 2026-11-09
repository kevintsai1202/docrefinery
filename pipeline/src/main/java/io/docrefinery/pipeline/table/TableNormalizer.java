package io.docrefinery.pipeline.table;

import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 統計表正規化：把二維表格轉成「一格一筆」的長格式事實（列標籤路徑 × 欄標籤路徑 × 數值），
 * 同時判斷期間、單位，並逐格驗證。確定性、不呼叫模型。
 *
 * <p>處理的版面特性：多層欄標題（逐層成欄標籤路徑）、分組列（「性別」「年齡」等沒有數值的列成為後續列的上層標籤）、
 * 年度標籤欄（「６９年 | 1980」兩欄皆為標籤）、引擎把多列併成一格（依列標籤中的年份個數拆開）。
 */
public final class TableNormalizer {

    /** 非空儲存格中數值比例低於此值的列／欄視為標籤。 */
    private static final double LABEL_NUMERIC_RATIO = 0.5;
    /** 標題列、標籤欄的上限。 */
    private static final int MAX_HEADER_ROWS = 4;
    private static final int MAX_LABEL_COLS = 3;
    private final List<Pattern> unitPatterns;
    /** 標籤中括號內的單位：「(千人)」「（%）」，單位字來自規則。 */
    private final Pattern labelUnit;
    /** 標籤本身就是單位（表頭「千人」「%」）。 */
    private final Pattern bareUnit;
    /** 規則中的缺值記號（例如勞動部「---」表示樣本過少），半形化後比對。 */
    private final java.util.Set<String> missingMarkers;

    /**
     * @param rules 領域的表格規則（單位樣式、標籤單位字），來自設定頁
     */
    public TableNormalizer(io.docrefinery.core.profile.TableRules rules) {
        this.unitPatterns = rules.unitPatterns().stream().map(Pattern::compile).toList();
        // 長的單位字放前面，「千元」不會被「元」先比對到
        String units = rules.labelUnits().stream().sorted((a, b) -> b.length() - a.length())
                .map(Pattern::quote).reduce((a, b) -> a + "|" + b).orElse("(?!)");
        this.labelUnit = Pattern.compile("[(（]\\s*(" + units + ")\\s*[)）]");
        this.bareUnit = Pattern.compile("^(" + units + ")$");
        this.missingMarkers = rules.missingMarkers().stream().map(TableNumbers::halfWidth)
                .collect(java.util.stream.Collectors.toSet());
    }

    /**
     * 正規化一個表格。
     *
     * @param table   表格
     * @param context 表格附近的文字（表名、單位、註），依距離由近到遠
     */
    public NormalizedTable normalize(TableBlock table, List<String> context) {
        String[][] grid = table.grid();
        int rows = table.numRows();
        int cols = table.numCols();
        List<String> issues = new ArrayList<>();
        if (rows == 0 || cols == 0) {
            return new NormalizedTable(null, 0, 0, List.of(), List.of("空表格"));
        }
        int headerRows = headerRows(table, grid);
        int labelCols = labelCols(grid, headerRows);
        if (labelCols == 0) {
            issues.add("缺列標籤（可能是跨頁表格的右半頁）");
        }
        String tableUnit = tableUnit(grid, headerRows, context);
        List<List<String>> colLabels = new ArrayList<>();
        for (int c = 0; c < cols; c++) {
            colLabels.add(columnLabels(grid, headerRows, c));
        }

        List<NormalizedFact> facts = new ArrayList<>();
        /** 數值區中沒有數字的文字格數。 */
        int textCells = 0;
        String group = null;
        for (int r = headerRows; r < rows; r++) {
            List<String> labelParts = new ArrayList<>();
            for (int c = 0; c < labelCols; c++) {
                String t = clean(grid[r][c]);
                if (!t.isEmpty() && !labelParts.contains(t)) {
                    labelParts.add(t);
                }
            }
            String label = String.join(" ", labelParts);
            boolean anyValue = false;
            for (int c = labelCols; c < cols; c++) {
                anyValue |= !clean(grid[r][c]).isEmpty();
            }
            if (!anyValue) {
                // 分組列：「性別」「年齡」成為後續列的上層標籤
                if (!label.isEmpty()) {
                    group = label;
                }
                continue;
            }
            int merged = TableNumbers.yearCount(label);
            if (merged >= 2 && rowSplits(grid[r], labelCols, merged)) {
                List<String> years = yearLabels(label, merged);
                for (int c = labelCols; c < cols; c++) {
                    String raw = clean(grid[r][c]);
                    if (raw.isEmpty()) {
                        continue;
                    }
                    List<BigDecimal> values = TableNumbers.split(raw, merged);
                    if (values == null) {
                        // 同列其他格拆得開、這格拆不開：歸到第一個年份並標驗證未過
                        facts.add(fact(r, c, path(group, years.getFirst()), colLabels.get(c), tableUnit, null, raw,
                                false, "合併列無法拆分"));
                        continue;
                    }
                    for (int i = 0; i < merged; i++) {
                        facts.add(fact(r, c, path(group, years.get(i)), colLabels.get(c), tableUnit,
                                values.get(i), raw, true, "由合併列拆出"));
                    }
                }
                continue;
            }
            List<String> rowPath = path(group, label);
            for (int c = labelCols; c < cols; c++) {
                String raw = clean(grid[r][c]);
                if (raw.isEmpty()) {
                    continue;
                }
                if (TableNumbers.isMissing(raw) || missingMarkers.contains(TableNumbers.halfWidth(raw))) {
                    facts.add(fact(r, c, rowPath, colLabels.get(c), tableUnit, null, raw, true, "缺值記號"));
                    continue;
                }
                if (!raw.matches(".*\\d.*") || raw.matches(".*\\d\\s*[～~]\\s*\\d.*")) {
                    // 數值區的純文字格（引擎把標籤放進數值欄）：不是數值，略過並記數
                    textCells++;
                    continue;
                }
                TableNumbers.Reading rd = TableNumbers.read(raw);
                facts.add(rd == null
                        ? fact(r, c, rowPath, colLabels.get(c), tableUnit, null, raw, false, "無法解析為單一數值")
                        : fact(r, c, rowPath, colLabels.get(c), tableUnit, rd, raw));
            }
        }
        facts = markMagnitudeOutliers(facts);
        long invalid = facts.stream().filter(f -> !f.valid()).count();
        if (invalid > 0) {
            issues.add("驗證未過的儲存格 " + invalid + " 個");
        }
        if (textCells > 0) {
            issues.add("數值區的文字格 " + textCells + " 個（已略過）");
        }
        return new NormalizedTable(tableUnit, headerRows, labelCols, facts, issues);
    }

    /** 標題列：引擎標記的表頭列（從第 0 列連續）；沒有標記時取開頭數值比例低的列。 */
    static int headerRows(TableBlock table, String[][] grid) {
        Set<Integer> flagged = new HashSet<>();
        for (TableCell cell : table.cells()) {
            if (cell.columnHeader()) {
                for (int r = cell.row(); r < cell.row() + cell.rowSpan(); r++) {
                    flagged.add(r);
                }
            }
        }
        int n = 0;
        if (!flagged.isEmpty()) {
            while (flagged.contains(n) && n < MAX_HEADER_ROWS) {
                n++;
            }
        }
        // 引擎沒標或少標：開頭仍是文字為主的列也算表頭
        while (n < Math.min(MAX_HEADER_ROWS, grid.length - 1) && numericRatio(grid[n]) < LABEL_NUMERIC_RATIO
                && !isGroupRow(grid[n])) {
            n++;
        }
        return Math.min(n, grid.length - 1);
    }

    /** 只有第一格有字的列（分組列），不是表頭。 */
    private static boolean isGroupRow(String[] row) {
        if (clean(row[0]).isEmpty()) {
            return false;
        }
        for (int c = 1; c < row.length; c++) {
            if (!clean(row[c]).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** 標籤欄：開頭數值比例低、或全是年份的欄；至少留一欄給數值。 */
    static int labelCols(String[][] grid, int headerRows) {
        int cols = grid[0].length;
        int n = 0;
        while (n < Math.min(MAX_LABEL_COLS, cols - 1)) {
            int nonEmpty = 0;
            int numeric = 0;
            boolean allYears = true;
            for (int r = headerRows; r < grid.length; r++) {
                String t = clean(grid[r][n]);
                if (t.isEmpty()) {
                    continue;
                }
                nonEmpty++;
                if (TableNumbers.looksNumeric(t)) {
                    numeric++;
                }
                allYears &= TableNumbers.isYearOnly(t);
            }
            boolean label = nonEmpty > 0 && ((double) numeric / nonEmpty < LABEL_NUMERIC_RATIO || allYears);
            if (!label) {
                break;
            }
            n++;
        }
        return n;
    }

    private static double numericRatio(String[] row) {
        int nonEmpty = 0;
        int numeric = 0;
        for (String s : row) {
            String t = clean(s);
            if (!t.isEmpty()) {
                nonEmpty++;
                if (TableNumbers.looksNumeric(t)) {
                    numeric++;
                }
            }
        }
        return nonEmpty == 0 ? 0 : (double) numeric / nonEmpty;
    }

    /** 欄標籤路徑：各標題列由上而下的文字，相鄰重複（合併儲存格展開）只留一個。 */
    private static List<String> columnLabels(String[][] grid, int headerRows, int c) {
        List<String> out = new ArrayList<>();
        for (int r = 0; r < headerRows; r++) {
            String t = cleanLabel(grid[r][c]);
            if (!t.isEmpty() && (out.isEmpty() || !out.getLast().equals(t))) {
                out.add(t);
            }
        }
        return out;
    }

    /** 合併列：過半的數值格能拆成 merged 個數值。 */
    private static boolean rowSplits(String[] row, int labelCols, int merged) {
        int nonEmpty = 0;
        int ok = 0;
        for (int c = labelCols; c < row.length; c++) {
            String raw = clean(row[c]);
            if (raw.isEmpty()) {
                continue;
            }
            nonEmpty++;
            if (TableNumbers.split(raw, merged) != null) {
                ok++;
            }
        }
        return nonEmpty > 0 && ok * 2 > nonEmpty;
    }

    /** 民國年（可帶月份）與西元年的樣式，依序嘗試。 */
    private static final List<Pattern> YEAR_TOKENS = List.of(
            Pattern.compile("\\d{2,3}\\s*年(?:\\s*\\d{1,2}\\s*月)?"),
            Pattern.compile("(?<!\\d)(?:19|20)\\d{2}(?!\\d)"));

    /** 合併列標籤中的各年份：民國年或西元年中個數等於 merged 的那一組（「８９年 ９０年 2000 2001」→ 89年、90年）。 */
    private static List<String> yearLabels(String label, int merged) {
        String s = TableNumbers.halfWidth(label);
        for (Pattern p : YEAR_TOKENS) {
            Matcher m = p.matcher(s);
            List<String> out = new ArrayList<>();
            while (m.find()) {
                out.add(m.group());
            }
            if (out.size() == merged) {
                return out;
            }
        }
        // 民國與西元混寫（「2023 １１３年」）：用相異年份（西元）
        List<Integer> years = TableNumbers.distinctYears(label);
        if (years.size() == merged) {
            return years.stream().map(String::valueOf).toList();
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i < merged; i++) {
            out.add(label);
        }
        return out;
    }

    /** 表格單位：依領域設定的單位樣式，先找附近文字，再找表頭格。 */
    private String tableUnit(String[][] grid, int headerRows, List<String> context) {
        List<String> sources = new ArrayList<>(context);
        for (int r = 0; r < headerRows; r++) {
            sources.addAll(Arrays.asList(grid[r]));
        }
        for (String s : sources) {
            if (s == null) {
                continue;
            }
            for (Pattern p : unitPatterns) {
                Matcher m = p.matcher(TableNumbers.halfWidth(s));
                if (m.find()) {
                    // 「（單位：%）」這類括號包住的寫法：去掉多抓到的右括號
                    String unit = m.group(1).strip();
                    return unit.contains("(") || unit.contains("（") ? unit : unit.replaceAll("[)）\\]】」]+$", "");
                }
            }
        }
        return null;
    }

    /**
     * 進階寫法的數值格：格內寫明的單位（%、‰）優先於標籤與表格單位，不同時記在說明；
     * 截斷值（&lt;0.1）不是精確數，value 留空但保留原文；±誤差與附註記號寫進說明（不影響驗證）。
     */
    private NormalizedFact fact(int r, int c, List<String> rowPath, List<String> colPath, String tableUnit,
                                TableNumbers.Reading rd, String raw) {
        List<String> notes = new ArrayList<>();
        if (rd.qualifier() != null) {
            notes.add("截斷值 " + rd.qualifier() + rd.value().toPlainString());
        }
        if (rd.error() != null) {
            notes.add("誤差 ±" + rd.error().toPlainString());
        }
        if (rd.note() != null) {
            notes.add("附註 " + rd.note());
        }
        NormalizedFact base = fact(r, c, rowPath, colPath, tableUnit, rd.qualifier() == null ? rd.value() : null, raw,
                true, notes.isEmpty() ? null : String.join("；", notes));
        if (rd.unit() == null) {
            return base;
        }
        String issue = base.issue();
        if (base.unit() != null && !base.unit().strip().equals(rd.unit())) {
            String conflict = "格內單位 " + rd.unit() + " 與欄位單位 " + base.unit().strip() + " 不同";
            issue = issue == null ? conflict : issue + "；" + conflict;
        }
        // 單位改成格內寫的，再套一次該單位的合理範圍
        boolean valid = true;
        BigDecimal v = base.value();
        if (v != null && "%".equals(rd.unit()) && v.abs().compareTo(BigDecimal.valueOf(100.5)) > 0) {
            valid = false;
            issue = "百分比超過 100";
        } else if (v != null && "‰".equals(rd.unit()) && v.abs().compareTo(BigDecimal.valueOf(1000.5)) > 0) {
            valid = false;
            issue = "千分比超過 1000";
        }
        return new NormalizedFact(r, c, base.rowLabels(), base.colLabels(), base.period(), rd.unit(), v, raw, valid,
                issue);
    }

    /** 一格的事實：單位以列、欄標籤中的單位優先，期間以列標籤優先。 */
    private NormalizedFact fact(int r, int c, List<String> rowPath, List<String> colPath, String tableUnit,
                                       BigDecimal value, String raw, boolean valid, String issue) {
        String unit = labelUnit(rowPath);
        if (unit == null) {
            unit = labelUnit(colPath);
        }
        if (unit == null) {
            unit = tableUnit;
        }
        String period = TableNumbers.period(String.join(" ", rowPath));
        if (period == null) {
            period = TableNumbers.period(String.join(" ", colPath));
        }
        if (valid && value != null && "%".equals(unit) && value.abs().compareTo(BigDecimal.valueOf(100.5)) > 0) {
            valid = false;
            issue = "百分比超過 100";
        }
        BigDecimal cap = unit == null ? null : COUNT_CAPS.get(unit.strip());
        if (valid && value != null && cap != null && value.abs().compareTo(cap) > 0) {
            // 人數、戶數超過全國量級（臺灣約 2,300 萬人）：多為多格被合併成一個數
            valid = false;
            issue = "超過合理量級（" + unit + " 上限 " + cap.toPlainString() + "，疑似多格合併）";
        }
        return new NormalizedFact(r, c, rowPath, colPath, period, unit, value, raw, valid, issue);
    }

    private String labelUnit(List<String> labels) {
        for (int i = labels.size() - 1; i >= 0; i--) {
            Matcher bare = bareUnit.matcher(TableNumbers.halfWidth(labels.get(i)).strip());
            if (bare.matches()) {
                return bare.group(1);
            }
            Matcher m = labelUnit.matcher(TableNumbers.halfWidth(labels.get(i)));
            if (m.find()) {
                return m.group(1);
            }
            String s = TableNumbers.halfWidth(labels.get(i));
            if (s.contains("比率") || s.contains("百分比") || s.endsWith("%")) {
                return "%";
            }
        }
        return null;
    }

    private static List<String> path(String group, String label) {
        group = group == null ? null : cleanLabel(group);
        label = label == null ? null : cleanLabel(label);
        List<String> out = new ArrayList<>();
        if (group != null && !group.equals(label)) {
            out.add(group);
        }
        if (label != null && !label.isEmpty()) {
            out.add(label);
        }
        return out;
    }

    /**
     * 標籤清理：去頭尾空白、合併連續空白，並去掉中文字之間的空白（PDF 換行把「運輸及倉儲業」拆成「運輸及 倉儲業」）。
     * 英文、數字與中文之間的空白保留（「113年 5月」「Not expected」）。
     * 逐字拆開的數字（三個以上單一數字以單一空白相隔，「2 0 2 3」）接回。
     */
    static String cleanLabel(String s) {
        String t = clean(s).replaceAll("(?<=\\p{IsHan}) (?=\\p{IsHan})", "");
        return SPACED_DIGITS.matcher(t).replaceAll(m -> m.group().replace(" ", ""));
    }

    /** 逐字拆開的數字：前後不接其他數字。 */
    private static final java.util.regex.Pattern SPACED_DIGITS =
            java.util.regex.Pattern.compile("(?<![\\d.])\\d(?: \\d){2,}(?![\\d.])");

    /** 人數、戶數單位的合理上限（臺灣人口約 2,300 萬人、戶數約 900 萬戶，取約 4 倍寬限）。 */
    static final Map<String, BigDecimal> COUNT_CAPS = Map.of(
            "人", BigDecimal.valueOf(100_000_000L), "千人", BigDecimal.valueOf(100_000L),
            "萬人", BigDecimal.valueOf(10_000L), "戶", BigDecimal.valueOf(40_000_000L),
            "千戶", BigDecimal.valueOf(40_000L), "萬戶", BigDecimal.valueOf(4_000L));

    /** 量級異常倍數：數值超過同列同單位中位數這個倍數，視為多格被合併成一個數。 */
    static final int MAGNITUDE_FACTOR = 100;

    /**
     * 量級異常的數值標記無效（多格被合併成一個數，例如「5 540」與「948」黏成 5,540,948）。
     * 以「同一列、同單位」的絕對值中位數為基準（至少 5 個有效數值），超過 MAGNITUDE_FACTOR 倍者標記：
     * 不用同欄比較——指標表的同一年度欄混有千人與百分比；合併常整欄發生，欄中位數本身就被灌大。
     * 同單位才比，避免人數與比率交錯排列的列互比。總計欄通常只是分組的數倍到數十倍，不會被標。
     */
    static List<NormalizedFact> markMagnitudeOutliers(List<NormalizedFact> facts) {
        Map<String, List<BigDecimal>> groups = new HashMap<>();
        facts.stream().filter(f -> f.valid() && f.value() != null)
                .forEach(f -> groups.computeIfAbsent(key(f), k -> new ArrayList<>()).add(f.value().abs()));
        Map<String, BigDecimal> limit = new HashMap<>();
        groups.forEach((k, values) -> {
            if (values.size() >= 5) {
                List<BigDecimal> sorted = values.stream().sorted().toList();
                BigDecimal median = sorted.get(sorted.size() / 2);
                if (median.signum() > 0) {
                    limit.put(k, median.multiply(BigDecimal.valueOf(MAGNITUDE_FACTOR)));
                }
            }
        });
        if (limit.isEmpty()) {
            return facts;
        }
        List<NormalizedFact> out = new ArrayList<>(facts.size());
        for (NormalizedFact f : facts) {
            BigDecimal max = f.valid() && f.value() != null ? limit.get(key(f)) : null;
            if (max != null && f.value().abs().compareTo(max) > 0) {
                out.add(new NormalizedFact(f.row(), f.col(), f.rowLabels(), f.colLabels(), f.period(), f.unit(), null,
                        f.raw(), false, "數值量級與同列差異過大（疑似多格合併）"));
            } else {
                out.add(f);
            }
        }
        return out;
    }

    /** 量級比較的分組：同一列、同單位。 */
    private static String key(NormalizedFact f) {
        return f.row() + "|" + f.unit();
    }

    /** 去頭尾空白、合併連續空白。 */
    private static String clean(String s) {
        return s == null ? "" : s.strip().replaceAll("\\s+", " ");
    }
}
