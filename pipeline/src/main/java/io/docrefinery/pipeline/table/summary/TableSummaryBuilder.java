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
 * </ul>
 */
public final class TableSummaryBuilder {

    /** 產生邏輯版本：改版時遞增，既有摘要會自動重算。 */
    public static final int VERSION = 1;
    /** 最多列幾欄。 */
    public static final int MAX_COLUMNS = 30;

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
        return out;
    }

    /** 一欄：標籤、期間、單位、總計、各分組最高最低。 */
    private static Map<String, Object> column(int col, List<SummaryFact> cells) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("col", col);
        c.put("label", String.join(" ", cells.get(0).colLabels()));
        cells.stream().map(SummaryFact::period).filter(Objects::nonNull).findFirst().ifPresent(p -> c.put("period", p));
        cells.stream().map(SummaryFact::unit).filter(Objects::nonNull).findFirst().ifPresent(u -> c.put("unit", u));
        cells.stream().filter(SummaryFact::total).findFirst().ifPresent(t -> c.put("total", cell(t)));

        // 分組（null＝沒有分組層的列）→ 非總計格
        Map<String, List<SummaryFact>> byGroup = new LinkedHashMap<>();
        cells.stream().filter(f -> !f.total()).forEach(f ->
                byGroup.computeIfAbsent(Objects.requireNonNullElse(group(f), ""), k -> new ArrayList<>()).add(f));
        List<Map<String, Object>> groups = new ArrayList<>();
        byGroup.forEach((g, list) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            if (!g.isEmpty()) {
                m.put("group", g);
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

    /** 一格：列號、列標籤（最後一層）、數值。 */
    private static Map<String, Object> cell(SummaryFact f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("row", f.rowNo());
        m.put("label", f.rowLabels().isEmpty() ? "" : f.rowLabels().get(f.rowLabels().size() - 1));
        m.put("value", f.value());
        return m;
    }

    /** 列分組：列標籤有多層時取第一層。 */
    private static String group(SummaryFact f) {
        return f.rowLabels().size() > 1 ? f.rowLabels().get(0) : null;
    }
}
