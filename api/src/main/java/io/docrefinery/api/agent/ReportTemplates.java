package io.docrefinery.api.agent;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 報告樣板：帶「插槽」的報告骨架（與報告同為 json-render flat spec，每個元素多 hint／required）。
 * 依問題挑樣板 → 把骨架交給 LLM 依 hint 填 props → 驗證後照骨架收斂（{@link #conform}）。
 *
 * <p>樣板格式（prompts/report-templates.json；之後的樣板編輯器存 report_template 資料表，同一格式）：
 * <pre>{"key","name","description","match":{"keywords":[],"types":[],"autoSelect":true},"spec":{"root","elements":{
 *   "鍵":{"type":"元件","hint":"給 LLM 的填寫說明","required":true,"props":{固定預設值},"children":[]}}}}</pre>
 * 去掉 hint／required 就是合法的報告 spec，編輯器可直接預覽。版面類元件（Slide、Columns…）的 props 以樣板為準。
 */
public final class ReportTemplates {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 版面類元件：props 以樣板為準，不採用 LLM 寫的。 */
    private static final Set<String> FIXED = Set.of("Columns", "Slide", "Divider", "Footnote", "SourceList");
    /** 必要元素至少要留下這個比例，否則改用自由版型。 */
    private static final double MIN_REQUIRED = 0.5;
    private static final List<Template> BUILTINS = load();

    private ReportTemplates() {
    }

    /**
     * 一個樣板。
     *
     * @param keywords   問題含這些詞時加分
     * @param types      問題類型（FACT／SECTION／TREND／FULL）符合時加分
     * @param autoSelect 是否參與自動挑選（需要額外資料的樣板為 false）
     */
    public record Template(String key, String name, String description, List<String> keywords, List<String> types,
                           boolean autoSelect, JsonNode spec) {
    }

    /** 收斂結果：spec 照骨架整理；missing 是缺少的必要元素；usable＝必要元素留下夠多，可以用。 */
    public record Conformed(Map<String, Object> spec, List<String> missing, boolean usable) {
    }

    /** 內建樣板。 */
    public static List<Template> builtins() {
        return BUILTINS;
    }

    private static List<Template> load() {
        try (InputStream in = ReportTemplates.class.getResourceAsStream("/prompts/report-templates.json")) {
            if (in == null) {
                throw new IllegalStateException("找不到 prompts/report-templates.json");
            }
            List<Template> out = new ArrayList<>();
            for (JsonNode t : JSON.readTree(in)) {
                out.add(parse(t));
            }
            return List.copyOf(out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 由 JSON 建立樣板（內建檔與資料表共用）。 */
    public static Template parse(JsonNode t) {
        JsonNode m = t.path("match");
        List<String> kw = new ArrayList<>();
        m.path("keywords").forEach(k -> kw.add(k.asString()));
        List<String> types = new ArrayList<>();
        m.path("types").forEach(k -> types.add(k.asString()));
        return new Template(t.path("key").asString(), t.path("name").asString(), t.path("description").asString(""),
                List.copyOf(kw), List.copyOf(types), m.path("autoSelect").asBoolean(true), t.path("spec"));
    }

    /**
     * 依問題挑樣板：每命中一個關鍵詞 2 分，問題類型符合 1 分；至少要命中一個關鍵詞，同分取清單前面的。沒有回 null（自由版型）。
     */
    public static Template pick(String question, String questionType, List<Template> templates) {
        Template best = null;
        int bestScore = 0;
        String q = question == null ? "" : question;
        for (Template t : templates) {
            if (!t.autoSelect()) {
                continue;
            }
            int hits = (int) t.keywords().stream().filter(q::contains).count();
            if (hits == 0) {
                continue;
            }
            int score = hits * 2 + (questionType != null && t.types().contains(questionType) ? 1 : 0);
            if (score > bestScore) {
                best = t;
                bestScore = score;
            }
        }
        return best;
    }

    /** 給 LLM 的骨架：每個元素只留 type、hint、children（固定 props 由程式補回，不讓 LLM 改）。 */
    public static String skeleton(Template t) {
        ObjectNode els = JSON.createObjectNode();
        for (var e : t.spec().path("elements").properties()) {
            ObjectNode one = JSON.createObjectNode();
            one.put("type", e.getValue().path("type").asString());
            one.put("hint", e.getValue().path("hint").asString(""));
            if (e.getValue().path("required").asBoolean(false)) {
                one.put("required", true);
            }
            one.set("children", e.getValue().path("children"));
            els.set(e.getKey(), one);
        }
        ObjectNode root = JSON.createObjectNode();
        root.put("root", t.spec().path("root").asString());
        root.set("elements", els);
        return JSON.writeValueAsString(root);
    }

    /**
     * 照骨架收斂驗證後的報告：只留樣板裡有、種類相同的元素；children 依樣板順序；版面元件的 props 用樣板的；
     * 根元素記下樣板（template、templateName）。必要元素留下不到一半時 usable＝false（改用自由版型）。
     */
    @SuppressWarnings("unchecked")
    public static Conformed conform(Map<String, Object> validated, Template t) {
        Map<String, Object> got = (Map<String, Object>) validated.get("elements");
        JsonNode tpl = t.spec().path("elements");
        String root = t.spec().path("root").asString();
        Map<String, Object> out = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        int required = 0;
        int kept = 0;
        for (var e : tpl.properties()) {
            boolean req = e.getValue().path("required").asBoolean(false);
            required += req ? 1 : 0;
            Map<String, Object> el = (Map<String, Object>) got.get(e.getKey());
            String type = e.getValue().path("type").asString();
            boolean fixed = FIXED.contains(type);
            if (el == null && fixed) {
                el = new LinkedHashMap<>(Map.of("type", type, "props", Map.of(), "children", List.of()));
            }
            if (el == null || !type.equals(el.get("type"))) {
                if (req) {
                    missing.add(e.getKey());
                }
                continue;
            }
            kept += req ? 1 : 0;
            Map<String, Object> clean = new LinkedHashMap<>(el);
            if (fixed) {
                clean.put("props", JSON.treeToValue(e.getValue().path("props"), LinkedHashMap.class));
            }
            out.put(e.getKey(), clean);
        }
        // children：依樣板順序，只留還在的
        for (var e : tpl.properties()) {
            Map<String, Object> el = (Map<String, Object>) out.get(e.getKey());
            if (el == null) {
                continue;
            }
            List<String> children = new ArrayList<>();
            e.getValue().path("children").forEach(c -> {
                if (out.containsKey(c.asString())) {
                    children.add(c.asString());
                }
            });
            el.put("children", children);
        }
        Map<String, Object> r = (Map<String, Object>) out.get(root);
        if (r != null) {
            Map<String, Object> props = new LinkedHashMap<>((Map<String, Object>) r.get("props"));
            props.put("template", t.key());
            props.put("templateName", t.name());
            r.put("props", props);
        }
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("root", root);
        spec.put("elements", out);
        boolean usable = r != null && (required == 0 || (double) kept / required >= MIN_REQUIRED);
        return new Conformed(spec, missing, usable);
    }
}
