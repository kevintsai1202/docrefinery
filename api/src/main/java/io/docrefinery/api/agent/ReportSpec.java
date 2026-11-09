package io.docrefinery.api.agent;

import io.docrefinery.pipeline.retrieval.RetrievalModels;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 圖文報告版面（json-render flat spec：root＋elements）的驗證與清理。規則與前端 `src/report/catalog.ts` 一致：
 * <ul>
 *   <li>只留目錄內的元件、從根可達的元素；根必須是 Report。只保留 type、props、children（去掉 visible、on、repeat、state）。</li>
 *   <li>Chart、KeyFigures、DataTable 的數值必須出現在 source 引用的資料內文（去千分位、去尾零後比對）；
 *       Chart、DataTable 有任一數值對不上就整個拿掉，KeyFigures 逐項拿掉。</li>
 *   <li>Figure 只能引用圖片切塊（chunkKind＝IMAGE）。</li>
 *   <li>段落中超出範圍的〔n〕引用拿掉。</li>
 *   <li>驗證後根下沒有任何內容，整份不採用（前端只顯示文字回答）。</li>
 * </ul>
 */
public final class ReportSpec {

    /**
     * 元件規則（frontend 的 catalog.ts 經 scripts/catalog-prompt.ts 產生 prompts/report-catalog.json）：
     * 元件清單與新元件的通用驗證規則都從這裡讀，前後端以同一份定義為準。
     */
    // JSON 要在 CATALOG 之前初始化（靜態欄位依宣告順序）
    private static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();
    private static final JsonNode CATALOG = loadCatalog();
    /** 目錄內的元件（24 種）。 */
    static final Set<String> TYPES = loadTypes();
    /** 可以有子元素的版面元件。 */
    private static final Set<String> CONTAINERS = Set.of("Report", "Section", "Columns", "Slide");
    private static final Set<String> CHART_KINDS = Set.of("line", "bar", "horizontal-bar", "stacked-bar", "pie", "area",
            "combo", "waterfall");
    private static final Pattern NUMBER = Pattern.compile("-?\\d[\\d,]*(?:\\.\\d+)?");
    private static final Pattern CITE = Pattern.compile("〔(\\d+)〕");
    /** 元素數上限（避免異常輸出）。 */
    private static final int MAX_ELEMENTS = 80;

    private ReportSpec() {
    }

    /**
     * 驗證結果。
     *
     * @param spec    清理後的版面（Map，可直接序列化）；不採用為 null
     * @param dropped 拿掉的元素與原因
     */
    public record Result(Object spec, List<String> dropped) {
    }

    /** 驗證並清理版面。contexts 的順序即引用編號 1..n。 */
    public static Result validate(JsonNode spec, List<RetrievalModels.Context> contexts) {
        List<String> dropped = new ArrayList<>();
        if (spec == null || !spec.path("root").isString() || !spec.path("elements").isObject()) {
            dropped.add("版面缺少 root 或 elements");
            return new Result(null, dropped);
        }
        JsonNode elements = spec.path("elements");
        String root = spec.path("root").asString();
        if (!"Report".equals(elements.path(root).path("type").asString(""))) {
            dropped.add("根元素不是 Report");
            return new Result(null, dropped);
        }
        List<Set<BigDecimal>> numbers = contexts.stream().map(c -> numbers(c.text())).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        Set<String> visiting = new HashSet<>();
        visit(root, elements, contexts, numbers, out, visiting, dropped);
        @SuppressWarnings("unchecked")
        List<String> rootChildren = (List<String>) ((Map<String, Object>) out.get(root)).get("children");
        if (rootChildren.isEmpty()) {
            dropped.add("驗證後沒有內容");
            return new Result(null, dropped);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("root", root);
        result.put("elements", out);
        return new Result(result, dropped);
    }

    /** 深度優先走訪：驗證元素，通過的放進 out（children 只留通過的）；回傳是否保留。 */
    private static boolean visit(String key, JsonNode elements, List<RetrievalModels.Context> contexts,
                                 List<Set<BigDecimal>> numbers, Map<String, Object> out, Set<String> visiting,
                                 List<String> dropped) {
        if (out.containsKey(key)) {
            return true;
        }
        if (!visiting.add(key) || out.size() >= MAX_ELEMENTS) {
            dropped.add(key + "：循環參照或元素過多");
            return false;
        }
        JsonNode el = elements.path(key);
        String type = el.path("type").asString("");
        if (!TYPES.contains(type)) {
            dropped.add(key + "：不在目錄內的元件「" + type + "」");
            return false;
        }
        JsonNode props = el.path("props");
        Map<String, Object> cleanProps = props(type, props, contexts, numbers);
        if (cleanProps == null) {
            dropped.add(key + "：" + type + " 的內容不完整或數值對不上引用資料");
            return false;
        }
        Map<String, Object> clean = new LinkedHashMap<>();
        clean.put("type", type);
        clean.put("props", cleanProps);
        List<String> children = new ArrayList<>();
        clean.put("children", children);
        out.put(key, clean);
        if (CONTAINERS.contains(type)) {
            for (JsonNode c : el.path("children")) {
                if (c.isString() && elements.has(c.asString())
                        && visit(c.asString(), elements, contexts, numbers, out, visiting, dropped)) {
                    children.add(c.asString());
                }
            }
            if (type.equals("Section") && children.isEmpty()) {
                out.remove(key);
                dropped.add(key + "：段落主題下沒有內容");
                return false;
            }
        }
        return true;
    }

    /** 依元件種類驗證並清理 props；不通過回 null。 */
    private static Map<String, Object> props(String type, JsonNode p, List<RetrievalModels.Context> contexts,
                                             List<Set<BigDecimal>> numbers) {
        Map<String, Object> m = new LinkedHashMap<>();
        switch (type) {
            case "Report" -> {
                if (!text(p, "title")) {
                    return null;
                }
                m.put("title", p.get("title").asString());
                m.put("summary", p.path("summary").isString() ? cites(p.get("summary").asString(), contexts.size()) : null);
            }
            case "Section" -> {
                if (!text(p, "title")) {
                    return null;
                }
                m.put("title", p.get("title").asString());
            }
            case "Paragraph" -> {
                if (!text(p, "text")) {
                    return null;
                }
                m.put("text", cites(p.get("text").asString(), contexts.size()));
            }
            case "Callout" -> {
                String tone = p.path("tone").asString("");
                if (!text(p, "text") || !(tone.equals("info") || tone.equals("warn"))) {
                    return null;
                }
                m.put("tone", tone);
                m.put("text", cites(p.get("text").asString(), contexts.size()));
            }
            case "KeyFigures" -> {
                List<Map<String, Object>> items = new ArrayList<>();
                for (JsonNode it : p.path("items")) {
                    int src = it.path("source").asInt(0);
                    if (text(it, "label") && it.path("value").isNumber() && valid(src, contexts)
                            && numbers.get(src - 1).contains(norm(it.get("value").decimalValue()))) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("label", it.get("label").asString());
                        item.put("value", it.get("value").decimalValue());
                        item.put("unit", it.path("unit").isString() ? it.get("unit").asString() : null);
                        item.put("source", src);
                        items.add(item);
                    }
                }
                if (items.isEmpty()) {
                    return null;
                }
                m.put("items", items);
            }
            case "Chart" -> {
                String kind = p.path("kind").asString("");
                List<Integer> src = sources(p.path("source"), contexts);
                List<String> categories = strings(p.path("categories"));
                if (!text(p, "title") || !CHART_KINDS.contains(kind) || src.isEmpty() || categories.isEmpty()
                        || !p.path("series").isArray() || p.path("series").isEmpty()) {
                    return null;
                }
                Set<BigDecimal> allowed = union(src, numbers);
                List<Map<String, Object>> series = new ArrayList<>();
                for (JsonNode s : p.path("series")) {
                    JsonNode values = s.path("values");
                    if (!text(s, "name") || !values.isArray() || values.size() != categories.size()) {
                        return null;
                    }
                    List<BigDecimal> vs = new ArrayList<>();
                    for (JsonNode v : values) {
                        if (v.isNull()) {
                            vs.add(null);
                        } else if (v.isNumber() && allowed.contains(norm(v.decimalValue()))) {
                            vs.add(v.decimalValue());
                        } else {
                            return null;
                        }
                    }
                    Map<String, Object> one = new LinkedHashMap<>();
                    one.put("name", s.get("name").asString());
                    one.put("values", vs);
                    series.add(one);
                }
                m.put("title", p.get("title").asString());
                m.put("kind", kind);
                m.put("unit", p.path("unit").isString() ? p.get("unit").asString() : null);
                m.put("categories", categories);
                m.put("series", series);
                m.put("source", src);
            }
            case "DataTable" -> {
                List<Integer> src = sources(p.path("source"), contexts);
                List<String> columns = strings(p.path("columns"));
                if (!text(p, "title") || src.isEmpty() || columns.isEmpty() || !p.path("rows").isArray()
                        || p.path("rows").isEmpty()) {
                    return null;
                }
                Set<BigDecimal> allowed = union(src, numbers);
                List<List<String>> rows = new ArrayList<>();
                for (JsonNode row : p.path("rows")) {
                    List<String> cells = strings(row);
                    if (cells.size() != columns.size()) {
                        return null;
                    }
                    for (String cell : cells) {
                        if (!allowed.containsAll(numbers(cell))) {
                            return null;
                        }
                    }
                    rows.add(cells);
                }
                m.put("title", p.get("title").asString());
                m.put("columns", columns);
                m.put("rows", rows);
                m.put("source", src);
            }
            case "Figure" -> {
                int src = p.path("source").asInt(0);
                if (!valid(src, contexts) || !"IMAGE".equals(contexts.get(src - 1).chunkKind())) {
                    return null;
                }
                m.put("source", src);
                m.put("caption", p.path("caption").isString() ? p.get("caption").asString() : null);
            }
            default -> {
                return generic(type, p, contexts, numbers);
            }
        }
        return m;
    }

    /** 讀元件規則檔。 */
    private static JsonNode loadCatalog() {
        try (java.io.InputStream in = ReportSpec.class.getResourceAsStream("/prompts/report-catalog.json")) {
            if (in == null) {
                throw new IllegalStateException("找不到 prompts/report-catalog.json（請在 frontend 執行 npx tsx scripts/catalog-prompt.ts）");
            }
            return JSON.readTree(in);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static Set<String> loadTypes() {
        Set<String> t = new java.util.LinkedHashSet<>();
        CATALOG.path("types").forEach(n -> t.add(n.asString()));
        return Set.copyOf(t);
    }

    /**
     * 新元件的通用驗證（依 report-catalog.json 的規則）：必填文字、列舉值、引用編號有效、
     * 數值路徑上的每個數字都出現在引用資料中；Quote 的文字必須是引用資料的原文。不通過回 null。
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> generic(String type, JsonNode p, List<RetrievalModels.Context> contexts,
                                               List<Set<BigDecimal>> numbers) {
        JsonNode rule = CATALOG.path("rules").path(type);
        if (rule.isMissingNode() || !p.isObject()) {
            return null;
        }
        for (JsonNode f : rule.path("text")) {
            if (!text(p, f.asString())) {
                return null;
            }
        }
        for (var e : rule.path("enums").properties()) {
            boolean ok = false;
            for (JsonNode v : e.getValue()) {
                ok |= v.asString().equals(p.path(e.getKey()).asString(""));
            }
            if (!ok) {
                return null;
            }
        }
        List<Integer> src = List.of();
        if (rule.path("source").isString()) {
            JsonNode s = p.path(rule.path("source").asString());
            src = s.isArray() ? sources(s, contexts) : valid(s.asInt(0), contexts) ? List.of(s.asInt()) : List.of();
            if (src.isEmpty()) {
                return null;
            }
        }
        Set<BigDecimal> allowed = union(src, numbers);
        for (JsonNode path : rule.path("numbers")) {
            for (JsonNode v : at(p, path.asString())) {
                if (v.isNull()) {
                    continue;
                }
                if (!v.isNumber() || !allowed.contains(norm(v.decimalValue()))) {
                    return null;
                }
            }
        }
        if (type.equals("Quote")) {
            String quote = p.path("text").asString("").replaceAll("\\s+", "");
            String original = contexts.get(src.getFirst() - 1).text().replaceAll("\\s+", "");
            if (quote.isEmpty() || !original.contains(quote)) {
                return null;
            }
        }
        return JSON.treeToValue(p, LinkedHashMap.class);
    }

    /** 依路徑取值：`a.b`、`items[].value`（陣列每一項）、`values[][]`（二維陣列每一格）。 */
    static List<JsonNode> at(JsonNode node, String path) {
        List<JsonNode> cur = List.of(node);
        for (String part : path.split("\\.")) {
            String name = part.replace("[]", "");
            int arrays = (part.length() - name.length()) / 2;
            List<JsonNode> next = new ArrayList<>();
            for (JsonNode n : cur) {
                next.add(n.path(name));
            }
            for (int i = 0; i < arrays; i++) {
                List<JsonNode> flat = new ArrayList<>();
                for (JsonNode n : next) {
                    n.forEach(flat::add);
                }
                next = flat;
            }
            cur = next;
        }
        return cur.stream().filter(n -> !n.isMissingNode()).toList();
    }

    /** 內文中的數字（去千分位、去尾零）。 */
    static Set<BigDecimal> numbers(String text) {
        Set<BigDecimal> out = new HashSet<>();
        if (text == null) {
            return out;
        }
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            try {
                out.add(norm(new BigDecimal(m.group().replace(",", ""))));
            } catch (NumberFormatException e) {
                // 例如「1,,2」：略過
            }
        }
        return out;
    }

    private static BigDecimal norm(BigDecimal v) {
        BigDecimal s = v.stripTrailingZeros();
        return s.scale() < 0 ? s.setScale(0) : s;
    }

    /** 去掉超出範圍的〔n〕。 */
    private static String cites(String text, int max) {
        return CITE.matcher(text).replaceAll(r -> {
            int n = Integer.parseInt(r.group(1));
            return n >= 1 && n <= max ? Matcher.quoteReplacement(r.group()) : "";
        });
    }

    private static boolean text(JsonNode p, String field) {
        return p.path(field).isString() && !p.get(field).asString().isBlank();
    }

    private static boolean valid(int n, List<RetrievalModels.Context> contexts) {
        return n >= 1 && n <= contexts.size();
    }

    private static List<Integer> sources(JsonNode node, List<RetrievalModels.Context> contexts) {
        List<Integer> out = new ArrayList<>();
        for (JsonNode n : node.isArray() ? node : List.of(node)) {
            if (n.isInt() && valid(n.asInt(), contexts) && !out.contains(n.asInt())) {
                out.add(n.asInt());
            } else if (!n.isMissingNode()) {
                return List.of();
            }
        }
        return out;
    }

    private static Set<BigDecimal> union(List<Integer> src, List<Set<BigDecimal>> numbers) {
        Set<BigDecimal> out = new HashSet<>();
        src.forEach(n -> out.addAll(numbers.get(n - 1)));
        return out;
    }

    private static List<String> strings(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (!node.isArray()) {
            return out;
        }
        for (JsonNode n : node) {
            if (n.isString()) {
                out.add(n.asString());
            } else if (n.isNumber()) {
                out.add(n.asString());
            } else {
                return List.of();
            }
        }
        return out;
    }
}
