package io.docrefinery.pipeline.table.align;

import io.docrefinery.core.profile.TableRules;
import io.docrefinery.pipeline.table.TableNumbers;
import io.docrefinery.storage.schema.DimensionRow;
import io.docrefinery.storage.schema.DimensionValueRow;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 事實的維度對齊（M3 階段 B）：列／欄標籤依專案維度的標準值與同義詞（正規化對照表）對到標準值，
 * 標出彙總格（總計、平均），依單位倍率換算標準值，並彙整對不到的標籤。確定性、不呼叫模型。
 *
 * <p>規則：
 * <ul>
 *   <li>標籤等於維度名稱（分組列「性別」「年齡」）：不是值，作為下一個標籤的維度提示；</li>
 *   <li>同一個鍵屬於多個維度時，優先提示的維度；</li>
 *   <li>改制前的值（有改制後的值）：維度記改制後的值，原值另存 {@code <代碼>_published}，跨年度才 join 得起來；</li>
 *   <li>期間、單位、純數字標籤略過（期間已另外正規化）。</li>
 * </ul>
 */
public final class TableAligner {

    /**
     * 一格事實的對齊輸入。
     *
     * @param id        事實 id
     * @param rowLabels 列標籤路徑
     * @param colLabels 欄標籤路徑
     * @param unit      單位
     * @param value     數值（可為 null）
     */
    public record FactInput(long id, List<String> rowLabels, List<String> colLabels, String unit, BigDecimal value) {
    }

    /**
     * 對齊結果。
     *
     * @param id         事實 id
     * @param dimensions 維度代碼 → 標準值
     * @param total      是否為彙總格
     * @param stdValue   標準值（單位換算後）
     * @param stdUnit    標準單位
     * @param indicator  指標名稱：不是維度值、彙總、期間或單位的標籤，依路徑順序以「 / 」串接；沒有為 null
     */
    public record FactResult(long id, Map<String, String> dimensions, boolean total, BigDecimal stdValue,
                             String stdUnit, String indicator) {
    }

    /**
     * 對不到的標籤（同一個鍵彙總）。
     *
     * @param key         正規化鍵
     * @param rawSamples  原始寫法（最多 5 種）
     * @param groupLabel  所在分組標籤（列標籤路徑的第一層），可能為 null
     * @param occurrences 出現次數
     */
    public record Unmatched(String key, List<String> rawSamples, String groupLabel, int occurrences) {
    }

    /** 字典中的一個對應。 */
    private record Entry(String code, String value, String replacedBy, String parent) {
    }

    /** 正規化鍵 → 對應（可能多個維度）。 */
    private final Map<String, List<Entry>> dictionary = new HashMap<>();
    /** 維度名稱的正規化鍵 → 代碼（分組提示）。 */
    private final Map<String, String> dimensionNames = new HashMap<>();
    private final Set<String> totals = new java.util.HashSet<>();
    private final Set<String> units = new java.util.HashSet<>();
    private final Map<String, TableRules.UnitConversion> conversions;
    /** 對不到的標籤：鍵 → 原始寫法、分組、次數。 */
    private final Map<String, String[]> unmatchedGroup = new LinkedHashMap<>();
    private final Map<String, Set<String>> unmatchedRaw = new LinkedHashMap<>();
    private final Map<String, Integer> unmatchedCount = new HashMap<>();

    /**
     * @param dimensions 專案的維度與標準值
     * @param rules      表格規則（彙總標籤、單位字、單位倍率）
     */
    public TableAligner(List<DimensionRow> dimensions, TableRules rules) {
        for (DimensionRow d : dimensions) {
            // 分組標籤的寫法：「年齡組」也寫成「年齡」「年齡別」，「教育程度」寫成「教育程度別」，「行業」寫成「行業別」
            String name = LabelKey.of(d.name());
            String stem = name.replaceAll("(組|別)$", "");
            for (String alias : java.util.List.of(name, stem, stem + "別", name + "別")) {
                dimensionNames.putIfAbsent(alias, d.code());
            }
            for (DimensionValueRow v : d.values()) {
                add(v.value(), new Entry(d.code(), v.value(), v.replacedBy(), v.parentValue()));
                for (String s : v.synonyms()) {
                    add(s, new Entry(d.code(), v.value(), v.replacedBy(), v.parentValue()));
                }
            }
        }
        rules.totalMarkers().forEach(t -> totals.add(LabelKey.of(t)));
        rules.labelUnits().forEach(u -> units.add(LabelKey.of(u)));
        this.conversions = rules.unitConversions();
    }

    private void add(String label, Entry e) {
        String key = LabelKey.of(label);
        if (!key.isEmpty()) {
            List<Entry> list = dictionary.computeIfAbsent(key, k -> new ArrayList<>());
            if (list.stream().noneMatch(x -> x.code().equals(e.code()))) {
                list.add(e);
            }
        }
    }

    /** 對齊一格。 */
    public FactResult align(FactInput f) {
        return align(f, true);
    }

    /**
     * 只看列標籤的維度（不記錄對不到的標籤），供「沿用上一列維度」判斷這一列本身有沒有維度值。
     */
    public Map<String, String> rowDimensions(List<String> rowLabels) {
        return align(new FactInput(0, rowLabels, List.of(), null, null), false).dimensions();
    }

    private FactResult align(FactInput f, boolean record) {
        Map<String, String> dims = new LinkedHashMap<>();
        /** 指標的組成標籤（原文去頭尾空白）。 */
        List<String> indicator = new ArrayList<>();
        boolean total = false;
        String group = f.rowLabels().isEmpty() ? null : f.rowLabels().getFirst();
        for (List<String> path : List.of(f.rowLabels(), f.colLabels())) {
            String hint = null;
            for (String label : path) {
                String key = LabelKey.of(label);
                if (key.isEmpty() || isIgnorable(label, key)) {
                    continue;
                }
                if (totals.contains(key) || totals.contains(stripUnitWords(key))) {
                    total = true;
                    continue;
                }
                String dimension = dimensionNames.get(key);
                if (dimension != null) {
                    hint = dimension;
                    continue;
                }
                Entry e = pick(key, hint);
                if (e == null) {
                    if (record) {
                        unmatched(key, label, group);
                    }
                    // 指標名稱清掉英文對照、單位說明、期間、彙總字樣與拆字空白
                    String name = IndicatorName.clean(label, totals, units);
                    if (!name.isEmpty() && !indicator.contains(name)) {
                        indicator.add(name);
                    }
                    continue;
                }
                if (!dims.containsKey(e.code())) {
                    if (e.replacedBy() != null) {
                        dims.put(e.code(), e.replacedBy());
                        dims.put(e.code() + "_published", e.value());
                    } else {
                        dims.put(e.code(), e.value());
                    }
                    // 行政區帶出所屬縣市（「大里區」→ 臺中市）
                    if ("district".equals(e.code()) && e.parent() != null) {
                        dims.putIfAbsent("region", e.parent());
                    }
                }
            }
        }
        BigDecimal std = f.value();
        String stdUnit = f.unit();
        TableRules.UnitConversion c = f.unit() == null ? null : conversions.get(f.unit());
        if (c != null) {
            stdUnit = c.unit();
            std = f.value() == null ? null : f.value().multiply(c.factor());
        }
        return new FactResult(f.id(), dims, total, std, stdUnit,
                indicator.isEmpty() ? null : String.join(" / ", indicator));
    }

    /** 鍵可能屬於多個維度：有提示用提示，否則取第一個。 */
    private Entry pick(String key, String hint) {
        List<Entry> list = dictionary.get(key);
        if (list == null) {
            // 「男性(千人)」去掉括號後是「男性」；「男性千人」這種單位黏在後面的再試一次
            list = dictionary.get(stripUnitWords(key));
        }
        if (list == null) {
            // 維度名稱黏在值前面（表頭合併：「性 女 Female」→「性女」）：去掉維度名稱的前綴再試一次，
            // 並限定在該維度，避免「性」字剛好開頭的其他詞誤配
            for (Map.Entry<String, String> name : dimensionNames.entrySet()) {
                String n = name.getKey();
                for (int len = n.length(); len >= 1; len--) {
                    String prefix = n.substring(0, len);
                    if (key.length() > len && key.startsWith(prefix)) {
                        List<Entry> rest = dictionary.get(key.substring(len));
                        if (rest != null) {
                            for (Entry e : rest) {
                                if (e.code().equals(name.getValue())) {
                                    return e;
                                }
                            }
                        }
                    }
                }
            }
        }
        if (list == null || list.isEmpty()) {
            return null;
        }
        if (hint != null) {
            for (Entry e : list) {
                if (e.code().equals(hint)) {
                    return e;
                }
            }
        }
        return list.getFirst();
    }

    /**
     * 期間（「113年」「2024」「114年10月」「7月底」）、單位說明（「單位：人、%」）、單位、純數字：不是維度值。
     * 期間已另外正規化，單位已另外記錄。
     */
    private boolean isIgnorable(String label, String key) {
        String k = key.replaceAll("單位[:：].*", "").replaceAll("^[:：]", "");
        if (k.isEmpty() || units.contains(k) || k.matches("[\\d.%~$]+")) {
            return true;
        }
        return k.replaceAll("\\d+年|\\d+月底?|\\d{4}|[、,]", "").isEmpty();
    }

    /** 去掉結尾的單位字（「男性千人」→「男性」）。 */
    private String stripUnitWords(String key) {
        for (String u : units) {
            if (!u.isEmpty() && key.endsWith(u) && key.length() > u.length()) {
                return key.substring(0, key.length() - u.length());
            }
        }
        return key;
    }

    private void unmatched(String key, String raw, String group) {
        unmatchedCount.merge(key, 1, Integer::sum);
        Set<String> samples = unmatchedRaw.computeIfAbsent(key, k -> new LinkedHashSet<>());
        if (samples.size() < 5) {
            samples.add(raw.strip());
        }
        unmatchedGroup.putIfAbsent(key, new String[] {group == null || LabelKey.of(group).equals(key) ? null : group});
    }

    /** 到目前為止對不到的標籤，依次數多到少。 */
    public List<Unmatched> unmatched() {
        List<Unmatched> out = new ArrayList<>();
        unmatchedCount.forEach((k, n) -> out.add(new Unmatched(k, List.copyOf(unmatchedRaw.get(k)),
                unmatchedGroup.get(k)[0], n)));
        out.sort((a, b) -> b.occurrences() - a.occurrences());
        return out;
    }
}
