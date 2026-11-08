package io.docrefinery.pipeline.table.summary;

import io.docrefinery.storage.table.TableFactStore.SummaryFact;
import io.docrefinery.storage.table.TableFactStore.SummaryTable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * 表格摘要 JSON（程式計算，不經 LLM）：以原表的欄（col_no）為單位，列出各欄的總計、各列分組內的最高與最低。
 *
 * <ul>
 *   <li>不依賴 indicator／dimensions：合併表頭被拆錯時（例如兩欄都叫「103年」），仍忠實反映原表；同標籤的欄不合併。</li>
 *   <li>最高最低只在同一列分組內比較（列標籤第一層，例如「年齡」「教育程度」），避免不同分組維度互比；排除總計列。</li>
 *   <li>數值用原表單位（table_fact.value／unit，不換算）；無效格不參與，只記數量。</li>
 *   <li>另有每列跨欄的最高最低（rows）：列是不同項目、欄是分類的表（收支表按職業別：哪個職業的消費支出最高），
 *       欄內比較沒有意義，要看這個方向。哪個方向有意義由之後的 highlights 步驟判斷。</li>
 * </ul>
 */
public final class TableSummaryBuilder {

    /** 產生邏輯版本：改版時遞增，既有摘要會自動重算。 */
    public static final int VERSION = 6;
    /** 增減類標籤（增減數、年增率、較上年、百分點變動）：不和水準值互比。 */
    static final java.util.regex.Pattern CHANGE = java.util.regex.Pattern.compile("增減|年增|增加率|成長率|較.{0,6}年|變動");
    /** 最多列幾欄。 */
    public static final int MAX_COLUMNS = 30;
    /** 輔助統計列（樣本數、標準差等）：不是表格的量，不和水準值比大小。 */
    static final java.util.regex.Pattern AUX = java.util.regex.Pattern.compile("樣本|標準差|變異係數|標準誤|信賴區間");
    /** 比率列：和人數、金額不同單位，另成一組。 */
    static final java.util.regex.Pattern PERCENT =
            java.util.regex.Pattern.compile("[%％]|比率|百分比|占.{0,10}比|結構比|比重|率$|率[(（]");
    /** 最多列幾列（每列跨欄比較）。 */
    public static final int MAX_ROWS = 40;

    private TableSummaryBuilder() {
    }

    /** 產生一張表的摘要。 */
    public static Map<String, Object> build(SummaryTable table, List<SummaryFact> facts) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", VERSION);
        out.put("title", table.title());
        if (table.seriesTitle() != null && !table.seriesTitle().equals(table.title())) {
            out.put("seriesTitle", table.seriesTitle());
        }
        out.put("unit", table.unit());

        List<SummaryFact> valid = facts.stream().filter(f -> f.valid() && f.value() != null).toList();
        out.put("rows", facts.stream().map(SummaryFact::rowNo).distinct().count());
        out.put("cols", facts.stream().map(SummaryFact::colNo).distinct().count());
        out.put("validFacts", valid.size());
        out.put("invalidFacts", (int) facts.stream().filter(f -> !f.valid()).count());
        out.put("periods", valid.stream().map(SummaryFact::period).filter(Objects::nonNull).distinct().sorted().toList());

        // 列分組：列標籤第一層（有多層時）
        LinkedHashSet<String> groups = new LinkedHashSet<>();
        facts.stream().sorted((a, b) -> Integer.compare(a.rowNo(), b.rowNo())).forEach(f -> {
            String g = group(f);
            if (g != null) {
                groups.add(g);
            }
        });
        out.put("rowGroups", List.copyOf(groups));

        Map<Integer, List<SummaryFact>> byCol = new TreeMap<>();
        valid.forEach(f -> byCol.computeIfAbsent(f.colNo(), k -> new ArrayList<>()).add(f));
        List<Map<String, Object>> columns = new ArrayList<>();
        for (Map.Entry<Integer, List<SummaryFact>> e : byCol.entrySet()) {
            if (columns.size() == MAX_COLUMNS) {
                break;
            }
            columns.add(column(e.getKey(), e.getValue()));
        }
        out.put("columns", columns);
        if (byCol.size() > MAX_COLUMNS) {
            out.put("truncatedColumns", byCol.size() - MAX_COLUMNS);
        }

        // 每列跨欄（至少兩欄有值才比較）
        Map<Integer, List<SummaryFact>> byRow = new TreeMap<>();
        valid.forEach(f -> byRow.computeIfAbsent(f.rowNo(), k -> new ArrayList<>()).add(f));
        List<Map<String, Object>> rowViews = new ArrayList<>();
        for (Map.Entry<Integer, List<SummaryFact>> e : byRow.entrySet()) {
            // 跨欄比較只比水準值欄（增減欄另計）
            List<SummaryFact> cells = isChange(e.getValue().get(0).rowLabels()) ? e.getValue()
                    : e.getValue().stream().filter(f -> !isChange(f.colLabels())).toList();
            if (cells.size() < 2) {
                continue;
            }
            if (rowViews.size() == MAX_ROWS) {
                break;
            }
            SummaryFact max = cells.get(0);
            SummaryFact min = cells.get(0);
            for (SummaryFact f : cells) {
                if (f.value().compareTo(max.value()) > 0) {
                    max = f;
                }
                if (f.value().compareTo(min.value()) < 0) {
                    min = f;
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("row", e.getKey());
            m.put("label", String.join(" > ", cells.get(0).rowLabels()));
            String kind = kind(cells.get(0).rowLabels());
            if (kind.equals("change")) {
                m.put("change", true);
            }
            if (kind.equals("aux")) {
                m.put("auxiliary", true);
            }
            if (isPercent(cells.get(0).rowLabels())) {
                m.put("unit", "%");
            }
            if (cells.get(0).total()) {
                m.put("total", true);
            }
            m.put("max", colCell(max));
            m.put("min", colCell(min));
            m.put("count", cells.size());
            rowViews.add(m);
        }
        out.put("rowsAcrossColumns", rowViews);
        long rowsWithValues = byRow.values().stream().filter(l -> l.size() >= 2).count();
        if (rowsWithValues > MAX_ROWS) {
            out.put("truncatedRows", rowsWithValues - MAX_ROWS);
        }
        return out;
    }

    /** 一欄：標籤、期間、單位、總計、各分組最高最低。 */
    private static Map<String, Object> column(int col, List<SummaryFact> cells) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("col", col);
        c.put("label", label(cells.get(0).colLabels()));
        // 欄期間：整欄同一期間才寫（時間序列表的列是年份，各格期間不同，不能拿第一格代表整欄）
        List<String> periods = cells.stream().map(SummaryFact::period).filter(Objects::nonNull).distinct().toList();
        if (periods.size() == 1) {
            c.put("period", periods.get(0));
        }
        cells.stream().map(SummaryFact::unit).filter(Objects::nonNull).findFirst().ifPresent(u -> c.put("unit", u));
        cells.stream().filter(SummaryFact::total).findFirst().ifPresent(t -> c.put("total", cell(t)));

        // 分組（null＝沒有分組層的列）→ 非總計格
        Map<String, List<SummaryFact>> byGroup = new LinkedHashMap<>();
        boolean changeColumn = isChange(cells.get(0).colLabels());
        if (changeColumn) {
            c.put("change", true);
        }
        // 增減列、輔助統計列不和水準值同組比較；比率列另成一組（增減欄本身全是增減，照常比）
        Map<String, String> kindOf = new LinkedHashMap<>();
        for (SummaryFact f : cells) {
            if (f.total()) {
                continue;
            }
            String kind = changeColumn ? "level" : kind(f.rowLabels());
            if (kind.equals("change") || kind.equals("aux")) {
                continue;
            }
            String g = Objects.requireNonNullElse(group(f), "");
            String key = g + "\u0000" + kind;
            kindOf.put(key, kind);
            byGroup.computeIfAbsent(key, k -> new ArrayList<>()).add(f);
        }
        List<Map<String, Object>> groups = new ArrayList<>();
        byGroup.forEach((key, list) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            String g = key.substring(0, key.indexOf('\u0000'));
            if (!g.isEmpty()) {
                m.put("group", g);
            }
            if (kindOf.get(key).equals("percent")) {
                m.put("kind", "percent");
                m.put("unit", "%");
            }
            SummaryFact max = list.get(0);
            SummaryFact min = list.get(0);
            for (SummaryFact f : list) {
                if (f.value().compareTo(max.value()) > 0) {
                    max = f;
                }
                if (f.value().compareTo(min.value()) < 0) {
                    min = f;
                }
            }
            m.put("max", cell(max));
            m.put("min", cell(min));
            m.put("count", list.size());
            groups.add(m);
        });
        c.put("groups", groups);
        return c;
    }

    /** 一格（跨欄比較用）：欄號、欄標籤、數值。 */
    private static Map<String, Object> colCell(SummaryFact f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("col", f.colNo());
        m.put("label", label(f.colLabels()));
        m.put("value", f.value());
        return m;
    }

    /** 一格：列號、列標籤（最後一層）、數值。 */
    private static Map<String, Object> cell(SummaryFact f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("row", f.rowNo());
        m.put("label", f.rowLabels().isEmpty() ? "" : f.rowLabels().get(f.rowLabels().size() - 1));
        m.put("value", f.value());
        return m;
    }

    /** 列的性質：change（增減）、aux（樣本數、標準差）、percent（比率）、level（水準值）。 */
    static String kind(List<String> labels) {
        if (isChange(labels)) {
            return "change";
        }
        if (labels.stream().anyMatch(l -> AUX.matcher(l).find())) {
            return "aux";
        }
        return isPercent(labels) ? "percent" : "level";
    }

    /** 是否為比率類標籤。 */
    static boolean isPercent(List<String> labels) {
        return labels.stream().anyMatch(l -> PERCENT.matcher(l).find());
    }

    /** 是否為增減類標籤。 */
    static boolean isChange(List<String> labels) {
        return labels.stream().anyMatch(l -> CHANGE.matcher(l).find());
    }

    /** 顯示用欄標籤：去掉「單位：…」片段（單位另有欄位）。 */
    static String label(List<String> labels) {
        return String.join(" ", labels).replaceAll("單位[:：]\\S*\\s*", "").strip();
    }

    /** 列分組：列標籤有多層時取第一層。 */
    private static String group(SummaryFact f) {
        return f.rowLabels().size() > 1 ? f.rowLabels().get(0) : null;
    }
}
