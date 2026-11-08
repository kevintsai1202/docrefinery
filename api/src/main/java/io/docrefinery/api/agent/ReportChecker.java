package io.docrefinery.api.agent;

import io.docrefinery.adapters.text.OcrTextNormalizer;
import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 圖文報告的收尾檢查（{@link ReportSpec} 驗證通過之後）：
 * <ol>
 *   <li>所有文字簡轉繁（台灣用字，沿用 OCR 的 opencc4j 規則）：LLM 排版時偶爾飄成簡體。</li>
 *   <li>Jev 一次請求平行判斷：每個 Paragraph／Callout 是否忠於已寫好的回答（不忠的拿掉）、
 *       整份報告與資料的對應度（偏低時報告開頭加提醒）、用字是否為台灣繁體（只記錄）。</li>
 * </ol>
 * 沒有 Jev 時只做簡轉繁。
 */
public class ReportChecker {

    /** 送進 Jev 的資料字元上限（同回答的對應度判斷）。 */
    private static final int MAX_SOURCE = 30_000;

    private static final JevQuestion SUPPORTED = new JevQuestion.Noul(
            "`report` 中的每個數字、年份與敘述，是否都能在 `source` 找到明確依據？",
            "報告的數字與敘述都直接出自資料，數值一致",
            "報告有資料沒有的數字或敘述、數值不符，或把推論寫成事實");
    private static final JevQuestion TRADITIONAL = new JevQuestion.Noul(
            "`report` 的文字是否全部使用台灣繁體中文（沒有簡體字，也沒有中國大陸用語）？",
            "全部是繁體字與台灣常用說法",
            "含簡體字，或用了中國大陸用語（例如「信息」「數據庫」「質量」指品質）");

    private final JevClient jev;

    /** @param jev 可為 null（不做 Jev 判斷） */
    public ReportChecker(JevClient jev) {
        this.jev = jev;
    }

    /**
     * 檢查結果。
     *
     * @param spec  檢查後的版面；段落全被拿掉時為 null（前端只顯示文字回答）
     * @param notes 檢查紀錄（拿掉的段落、依據偏低、用字不符）
     */
    public record Checked(Map<String, Object> spec, List<String> notes) {
    }

    /**
     * 簡轉繁並以 Jev 檢查。
     *
     * @param spec          {@link ReportSpec} 產出的版面（會就地修改）
     * @param answer        已寫好的回答
     * @param source        編號資料全文
     * @param threshold     機率低於此值視為不通過（設定 query.min-support）
     * @param correlationId 稽核關聯 ID
     */
    @SuppressWarnings("unchecked")
    public Checked check(Map<String, Object> spec, String answer, String source, double threshold,
                         String correlationId) {
        toTraditional(spec);
        List<String> notes = new ArrayList<>();
        if (jev == null) {
            return new Checked(spec, notes);
        }
        Map<String, Object> elements = (Map<String, Object>) spec.get("elements");
        // 要判斷忠實度的段落（鍵與文字，順序即題號）
        List<String> keys = new ArrayList<>();
        List<String> paragraphs = new ArrayList<>();
        StringBuilder report = new StringBuilder();
        elements.forEach((k, v) -> {
            Map<String, Object> el = (Map<String, Object>) v;
            Map<String, Object> props = (Map<String, Object>) el.get("props");
            props.values().forEach(p -> appendText(report, p));
            String type = (String) el.get("type");
            if (("Paragraph".equals(type) || "Callout".equals(type)) && props.get("text") instanceof String t) {
                keys.add(k);
                paragraphs.add(t);
            }
        });
        Map<String, JevQuestion> questions = new LinkedHashMap<>();
        for (int i = 0; i < paragraphs.size(); i++) {
            questions.put("faithful_" + i, new JevQuestion.Noul(
                    "`paragraphs[" + i + "]` 的內容（數字、結論、比較）是否都出自 `answer`，沒有新增 `answer` 沒有的說法？",
                    "段落只是 `answer` 內容的節錄或改寫，沒有新增結論或數字",
                    "段落有 `answer` 沒有的結論、數字或推論，或與 `answer` 矛盾"));
        }
        questions.put("supported", SUPPORTED);
        questions.put("traditional", TRADITIONAL);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("answer", answer == null ? "" : answer);
        state.put("source", source.length() > MAX_SOURCE ? source.substring(0, MAX_SOURCE) : source);
        state.put("report", report.toString());
        state.put("paragraphs", paragraphs);
        Map<String, JevAnswer> a = jev.ask("report-quality", state, questions, correlationId);

        // 1. 不忠於回答的段落拿掉
        for (int i = 0; i < keys.size(); i++) {
            double p = prob(a.get("faithful_" + i));
            if (p < threshold) {
                remove(spec, keys.get(i));
                notes.add("拿掉 %s：與回答不符（%.2f）".formatted(keys.get(i), p));
            }
        }
        String root = (String) spec.get("root");
        List<String> rootChildren = (List<String>) ((Map<String, Object>) elements.get(root)).get("children");
        if (rootChildren.isEmpty()) {
            notes.add("段落都與回答不符，不採用圖文報告");
            return new Checked(null, notes);
        }
        // 2. 整體依據偏低：報告開頭加提醒
        double support = prob(a.get("supported"));
        if (support < threshold) {
            String key = "jev-support";
            Map<String, Object> callout = new LinkedHashMap<>();
            callout.put("type", "Callout");
            callout.put("props", new LinkedHashMap<>(Map.of("tone", "warn",
                    "text", "報告與資料的對應度偏低（%.2f），請核對引用的來源。".formatted(support))));
            callout.put("children", new ArrayList<>());
            elements.put(key, callout);
            rootChildren.addFirst(key);
            notes.add("報告依據偏低（%.2f）".formatted(support));
        }
        // 3. 用字（已轉繁，只記錄）
        double traditional = prob(a.get("traditional"));
        if (traditional < threshold) {
            notes.add("用字可能不是台灣繁體（%.2f）".formatted(traditional));
        }
        return new Checked(spec, notes);
    }

    /** 版面中所有字串值簡轉繁（type 與鍵都是英文，轉了不變）。 */
    @SuppressWarnings("unchecked")
    static void toTraditional(Object node) {
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<String, Object> e : ((Map<String, Object>) map).entrySet()) {
                if (e.getValue() instanceof String s) {
                    e.setValue(OcrTextNormalizer.text(s));
                } else {
                    toTraditional(e.getValue());
                }
            }
        } else if (node instanceof List<?> list) {
            List<Object> l = (List<Object>) list;
            for (int i = 0; i < l.size(); i++) {
                if (l.get(i) instanceof String s) {
                    l.set(i, OcrTextNormalizer.text(s));
                } else {
                    toTraditional(l.get(i));
                }
            }
        }
    }

    /** 從所有 Report／Section 的 children 拿掉元素；Section 因此變空時一併拿掉。 */
    @SuppressWarnings("unchecked")
    private static void remove(Map<String, Object> spec, String key) {
        Map<String, Object> elements = (Map<String, Object>) spec.get("elements");
        elements.remove(key);
        List<String> emptied = new ArrayList<>();
        elements.forEach((k, v) -> {
            Map<String, Object> el = (Map<String, Object>) v;
            List<String> children = (List<String>) el.get("children");
            if (children.remove(key) && children.isEmpty() && "Section".equals(el.get("type"))) {
                emptied.add(k);
            }
        });
        emptied.forEach(k -> remove(spec, k));
    }

    /** 把 props 裡的文字（含巢狀清單）串起來給 Jev 看。 */
    private static void appendText(StringBuilder sb, Object v) {
        if (v instanceof String s) {
            sb.append(s).append('\n');
        } else if (v instanceof Map<?, ?> m) {
            m.values().forEach(x -> appendText(sb, x));
        } else if (v instanceof List<?> l) {
            l.forEach(x -> appendText(sb, x));
        } else if (v instanceof Number n) {
            sb.append(n).append(' ');
        }
    }

    private static double prob(JevAnswer a) {
        return a instanceof JevAnswer.Noul n ? n.probability() : 1;
    }
}
