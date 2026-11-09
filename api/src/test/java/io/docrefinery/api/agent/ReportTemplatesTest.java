package io.docrefinery.api.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 報告樣板：內建 12 個樣板的結構正確、依問題自動挑選、LLM 輸出照樣板骨架收斂。
 */
class ReportTemplatesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void 內建樣板結構正確() {
        List<ReportTemplates.Template> all = ReportTemplates.builtins();
        assertThat(all).hasSize(12);
        for (ReportTemplates.Template t : all) {
            JsonNode els = t.spec().path("elements");
            assertThat(els.path(t.spec().path("root").asString()).path("type").asString()).as(t.key()).isEqualTo("Report");
            for (var e : els.properties()) {
                assertThat(ReportSpec.TYPES).as(t.key() + "." + e.getKey()).contains(e.getValue().path("type").asString());
                for (JsonNode c : e.getValue().path("children")) {
                    assertThat(els.has(c.asString())).as(t.key() + " 子元素 " + c.asString()).isTrue();
                }
            }
        }
    }

    @Test
    void 依問題挑樣板_沒命中為自由版型() {
        List<ReportTemplates.Template> all = ReportTemplates.builtins();
        assertThat(ReportTemplates.pick("比較 112 年與 113 年勞工對整體工作的滿意情形", "FACT", all)).extracting(ReportTemplates.Template::key).isEqualTo("two-period");
        assertThat(ReportTemplates.pick("近五年失業率的趨勢", "TREND", all)).extracting(ReportTemplates.Template::key).isEqualTo("trend");
        assertThat(ReportTemplates.pick("各縣市的失業率", "FACT", all)).extracting(ReportTemplates.Template::key).isEqualTo("regional");
        assertThat(ReportTemplates.pick("哪個行業平均薪資最高", "FACT", all)).extracting(ReportTemplates.Template::key).isEqualTo("ranking");
        assertThat(ReportTemplates.pick("你好", "FACT", all)).isNull();
        // 不自動選用的樣板（需要稽核資料）不會被挑中
        assertThat(ReportTemplates.pick("稽核品質加總錯誤", "FACT", all)).isNull();
    }

    /** 驗證後的版面（Map 形式）。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> spec(String json) {
        return JSON.readValue(json, LinkedHashMap.class);
    }

    @Test
    void 照樣板骨架收斂_多的與種類不對的拿掉_子元素依樣板順序() {
        ReportTemplates.Template t = ReportTemplates.builtins().stream().filter(x -> x.key().equals("two-period")).findFirst().orElseThrow();
        Map<String, Object> out = spec("""
                {"root":"r","elements":{
                 "r":{"type":"Report","props":{"title":"比較","summary":null},"children":["s2","s1","extra"]},
                 "s1":{"type":"Section","props":{"title":"主要變化"},"children":["h","d"]},
                 "d":{"type":"Delta","props":{"label":"x"},"children":[]},
                 "h":{"type":"Paragraph","props":{"text":"種類不對"},"children":[]},
                 "s2":{"type":"Section","props":{"title":"對照"},"children":["ch"]},
                 "ch":{"type":"Chart","props":{"title":"t"},"children":[]},
                 "extra":{"type":"Paragraph","props":{"text":"多的"},"children":[]}}}
                """);
        ReportTemplates.Conformed c = ReportTemplates.conform(out, t);
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> els = (Map<String, Map<String, Object>>) c.spec().get("elements");
        assertThat(els).containsKeys("r", "s1", "s2", "d", "ch").doesNotContainKeys("extra", "h");
        assertThat(els.get("r").get("children")).isEqualTo(List.of("s1", "s2"));
        assertThat(els.get("s1").get("children")).isEqualTo(List.of("d"));
        assertThat(c.missing()).contains("h");
        assertThat(c.usable()).isTrue();
        @SuppressWarnings("unchecked")
        Map<String, Object> rootProps = (Map<String, Object>) els.get("r").get("props");
        assertThat(rootProps).containsEntry("template", "two-period").containsEntry("templateName", "兩期比較");
    }

    @Test
    void 必要元素留不到一半就改用自由版型() {
        ReportTemplates.Template t = ReportTemplates.builtins().stream().filter(x -> x.key().equals("two-period")).findFirst().orElseThrow();
        Map<String, Object> out = spec("""
                {"root":"r","elements":{"r":{"type":"Report","props":{"title":"x","summary":null},"children":["s1"]},
                 "s1":{"type":"Section","props":{"title":"y"},"children":["p"]},
                 "p":{"type":"Paragraph","props":{"text":"z"},"children":[]}}}
                """);
        assertThat(ReportTemplates.conform(out, t).usable()).isFalse();
    }

    @Test
    void 樣板骨架給LLM時去掉固定props_只留種類與提示() {
        ReportTemplates.Template t = ReportTemplates.builtins().getFirst();
        String skeleton = ReportTemplates.skeleton(t);
        assertThat(skeleton).contains("\"hint\"", "\"type\":\"Report\"", "\"children\"");
        assertThat(new ArrayList<>(List.of(skeleton))).isNotEmpty();
    }
}
