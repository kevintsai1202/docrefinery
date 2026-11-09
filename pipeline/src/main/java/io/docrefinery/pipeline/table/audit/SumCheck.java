package io.docrefinery.pipeline.table.audit;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 表內加總一致性（稽核第一項，確定性、不呼叫模型）：合計格應等於同層細項的加總。
 * <p>
 * 列方向（同一欄內，合計在列標籤）與欄方向（同一列內，合計在欄標籤）各查一次，規則相同：
 * <ul>
 *   <li>合計標籤在路徑第 d 段（前綴 P、後綴 S）。候選細項組：① 同層兄弟（P＋x＋S）；② 下一層依第 d 段分組
 *       （P＋g＋x＋S，每個 g 一組，例如「員工規模」「製造業」各一組）；③ 各組小計（P＋g＋合計＋S）。</li>
 *   <li>④ 有小計的類別取小計、沒細分的類別取本身，合成一組。</li>
 *   <li>⑤ 沒細分的類別取本身、有細分的類別取各細項，合成一組。標籤含「樣本」的不算細項。</li>
 *   <li>任一完整組（兩項以上、都有值、單位與合計相同）加得起來就算一致；都加不起來才回報。
 *       不完整的組（有空值）不判，避免續表空白列誤報。</li>
 *   <li>比率、平均、增減、指數等不能相加的列或欄整個略過。</li>
 *   <li>容許四捨五入：|差| < (細項數＋1) × 0.5 × 10^-小數位數。</li>
 * </ul>
 */
public final class SumCheck {

    /** 可相加的合計標籤（不含「平均」：平均不是加總）。 */
    static final java.util.Set<String> MARKERS = java.util.Set.of("總計", "合計", "總數", "計", "小計", "共計", "總和",
            "全體", "總額");
    /** 不能相加的數值。 */
    static final Pattern NON_ADDITIVE = Pattern.compile("%|％|率|比|增減|增加|減少|成長|平均|中位|指數|百分點|每|複選|\\(分\\)|（分）|分數");

    /** 樣本數之類的計數欄（不是分配的一部分）。 */
    static final Pattern SAMPLE = Pattern.compile("樣本");

    private SumCheck() {
    }

    /** 方向：ROW＝合計在列標籤（往下加），COLUMN＝合計在欄標籤（往右加）。 */
    public enum Axis { ROW, COLUMN }

    /** 一格數值。 */
    public record Cell(int row, int col, List<String> rowLabels, List<String> colLabels, BigDecimal value,
                       String unit) {
    }

    /** 細項。 */
    public record Part(String label, int row, int col, BigDecimal value) {
    }

    /**
     * 不一致的合計。
     *
     * @param parts 最接近的一組細項（差距最小）
     */
    public record Finding(Axis axis, int row, int col, String totalLabel, BigDecimal total, BigDecimal sum,
                          BigDecimal diff, List<Part> parts) {
    }

    /** 檢查一張表的所有格。 */
    public static List<Finding> check(List<Cell> cells) {
        List<Finding> out = new ArrayList<>();
        out.addAll(axis(cells, Axis.ROW));
        out.addAll(axis(cells, Axis.COLUMN));
        return out;
    }

    /** 一個方向：依另一方向的標籤分線（列方向＝同一欄），逐線檢查。 */
    private static List<Finding> axis(List<Cell> cells, Axis axis) {
        Function<Cell, List<String>> path = axis == Axis.ROW ? Cell::rowLabels : Cell::colLabels;
        Function<Cell, Integer> line = axis == Axis.ROW ? Cell::col : Cell::row;
        Function<Cell, List<String>> other = axis == Axis.ROW ? Cell::colLabels : Cell::rowLabels;
        Map<Integer, List<Cell>> lines = new LinkedHashMap<>();
        cells.forEach(c -> lines.computeIfAbsent(line.apply(c), k -> new ArrayList<>()).add(c));
        List<Finding> out = new ArrayList<>();
        for (List<Cell> ln : lines.values()) {
            if (ln.stream().anyMatch(c -> nonAdditive(other.apply(c)))) {
                continue;
            }
            for (Cell t : ln) {
                List<String> p = path.apply(t);
                int d = markerIndex(p);
                if (d < 0 || t.value() == null || nonAdditive(p) || nonAdditive(List.of(nz(t.unit())))) {
                    continue;
                }
                List<List<Cell>> groups = groups(ln, path, p, d);
                List<List<Cell>> complete = groups.stream().filter(g -> g.size() >= 2 && g.stream().allMatch(c ->
                        c.value() != null && Objects.equals(nz(c.unit()), nz(t.unit())) && !nonAdditive(path.apply(c))))
                        .toList();
                if (complete.isEmpty()) {
                    continue;
                }
                Finding best = null;
                boolean ok = false;
                for (List<Cell> g0 : complete) {
                    List<Cell> g = usableParts(t, g0, path);
                    if (g == null) {
                        continue;
                    }
                    if (g.isEmpty()) {
                        ok = true;
                        break;
                    }
                    BigDecimal sum = g.stream().map(Cell::value).reduce(BigDecimal.ZERO, BigDecimal::add);
                    BigDecimal diff = t.value().subtract(sum);
                    if (diff.abs().compareTo(tolerance(t, g)) < 0) {
                        ok = true;
                        break;
                    }
                    if (best == null || diff.abs().compareTo(best.diff().abs()) < 0) {
                        best = new Finding(axis, t.row(), t.col(), String.join(" > ", p), t.value(), sum, diff,
                                g.stream().map(c -> new Part(String.join(" > ", path.apply(c)), c.row(), c.col(),
                                        c.value())).toList());
                    }
                }
                if (!ok && best != null) {
                    out.add(best);
                }
            }
        }
        return out;
    }

    /**
     * 整理一組細項，判斷能不能當加總比對：
     * <ul>
     *   <li>合計是 100（百分比分配）時，大於 100 的細項是樣本數之類的計數，不算細項。</li>
     *   <li>有細項等於合計（隱含小計，例如「臺灣地區」）：其餘細項加起來也等於合計就算一致，否則不判。
     *       隱含小計與其他細項並列時（全部加總扣掉某一項＝合計，至少四項），也算一致。</li>
     *   <li>合計小於最大細項：細項是比率或平均（另一方向的分配），不是加總，不判。</li>
     * </ul>
     *
     * @return 要比對的細項；空清單＝已確認一致；null＝這組不能判
     */
    private static List<Cell> usableParts(Cell t, List<Cell> group, Function<Cell, List<String>> path) {
        List<Cell> g = group.stream().filter(c -> path.apply(c).stream().noneMatch(l -> SAMPLE.matcher(l).find()))
                .toList();
        BigDecimal hundred = BigDecimal.valueOf(100);
        if (t.value().subtract(hundred).abs().compareTo(new BigDecimal("0.5")) <= 0) {
            g = g.stream().filter(c -> c.value().compareTo(hundred.add(new BigDecimal("0.5"))) <= 0).toList();
        }
        if (g.size() < 2) {
            return null;
        }
        for (Cell c : g) {
            if (t.value().subtract(c.value()).abs().compareTo(tolerance(t, List.of(c))) < 0) {
                List<Cell> rest = g.stream().filter(x -> x != c).toList();
                BigDecimal sum = rest.stream().map(Cell::value).reduce(BigDecimal.ZERO, BigDecimal::add);
                return t.value().subtract(sum).abs().compareTo(tolerance(t, rest)) < 0 ? List.of() : null;
            }
        }
        // 隱含小計與其他細項並列（例如 總計＝臺灣地區＋其他區域，臺灣地區＝北＋中＋南＋東）：
        // 全部加總扣掉這個小計就等於合計
        BigDecimal all = g.stream().map(Cell::value).reduce(BigDecimal.ZERO, BigDecimal::add);
        for (Cell c : g) {
            if (t.value().subtract(all.subtract(c.value())).abs().compareTo(tolerance(t, g)) < 0
                    && c.value().compareTo(t.value()) < 0 && g.size() >= 4) {
                return List.of();
            }
        }
        BigDecimal max = g.stream().map(Cell::value).max(BigDecimal::compareTo).orElseThrow();
        if (t.value().compareTo(max) < 0) {
            return null;
        }
        return g;
    }

    /** 候選細項組（見類別說明 ①②③）。 */
    private static List<List<Cell>> groups(List<Cell> ln, Function<Cell, List<String>> path, List<String> p, int d) {
        List<String> prefix = p.subList(0, d);
        List<String> suffix = p.subList(d + 1, p.size());
        List<Cell> siblings = new ArrayList<>();
        List<Cell> subtotals = new ArrayList<>();
        Map<String, List<Cell>> nested = new LinkedHashMap<>();
        for (Cell c : ln) {
            List<String> q = path.apply(c);
            if (!startsWith(q, prefix) || !endsWith(q, suffix)) {
                continue;
            }
            int n = q.size() - prefix.size() - suffix.size();
            if (n == 1 && !isMarker(q.get(d))) {
                siblings.add(c);
            } else if (n == 2 && !isMarker(q.get(d))) {
                if (isMarker(q.get(d + 1))) {
                    subtotals.add(c);
                } else {
                    nested.computeIfAbsent(q.get(d), k -> new ArrayList<>()).add(c);
                }
            }
        }
        List<List<Cell>> out = new ArrayList<>();
        out.add(siblings);
        out.add(subtotals);
        out.addAll(nested.values());
        // ④ 有小計的類別取小計、沒細分的類別取本身（例如：必須到場＋部分遠距小計＋全部遠距小計）
        if (!subtotals.isEmpty() && !siblings.isEmpty()) {
            java.util.Set<String> withSubtotal = new java.util.HashSet<>();
            subtotals.forEach(c -> withSubtotal.add(path.apply(c).get(d)));
            boolean covered = nested.keySet().stream().allMatch(withSubtotal::contains);
            if (covered) {
                List<Cell> mixed = new ArrayList<>(subtotals);
                siblings.stream().filter(c -> !withSubtotal.contains(path.apply(c).get(d))).forEach(mixed::add);
                out.add(mixed);
            }
        }
        // ⑤ 沒細分的類別取本身、有細分的取各細項（不需要小計）
        if (!nested.isEmpty() && !siblings.isEmpty()) {
            List<Cell> leaves = new ArrayList<>();
            siblings.stream().filter(c -> !nested.containsKey(path.apply(c).get(d))).forEach(leaves::add);
            nested.values().forEach(leaves::addAll);
            out.add(leaves);
        }
        return out;
    }

    /** 四捨五入容許誤差：(細項數＋1) × 0.5 × 10^-小數位數（合計本身也是四捨五入後的值）。 */
    /**
     * 合計與細項是否平衡（容許誤差與檢查時相同：每格各容許半個最小單位）。
     * 給 AuditVerifier 驗證 LLM 建議的修正值用。
     */
    public static boolean balances(BigDecimal total, List<BigDecimal> parts) {
        Cell t = new Cell(0, 0, List.of(), List.of(), total, null);
        List<Cell> cs = parts.stream().map(v -> new Cell(0, 0, List.of(), List.of(), v, null)).toList();
        BigDecimal sum = parts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return total.subtract(sum).abs().compareTo(tolerance(t, cs)) < 0;
    }

    private static BigDecimal tolerance(Cell total, List<Cell> parts) {
        int scale = Math.max(0, total.value().scale());
        for (Cell c : parts) {
            scale = Math.max(scale, c.value().scale());
        }
        return BigDecimal.valueOf(5L * (parts.size() + 1), scale + 1);
    }

    /** 路徑中第一個合計標籤的位置；沒有回 -1。 */
    static int markerIndex(List<String> path) {
        for (int i = 0; i < path.size(); i++) {
            if (isMarker(path.get(i))) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isMarker(String label) {
        return label != null && MARKERS.contains(label.replaceAll("\\s+", ""));
    }

    private static boolean nonAdditive(List<String> labels) {
        return labels.stream().anyMatch(l -> l != null && NON_ADDITIVE.matcher(l).find());
    }

    private static boolean startsWith(List<String> q, List<String> prefix) {
        return q.size() >= prefix.size() && q.subList(0, prefix.size()).equals(prefix);
    }

    private static boolean endsWith(List<String> q, List<String> suffix) {
        return q.size() >= suffix.size() && q.subList(q.size() - suffix.size(), q.size()).equals(suffix);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
