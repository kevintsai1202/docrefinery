package io.docrefinery.api.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 圖文報告的收尾檢查：簡轉繁、Jev 判斷段落忠於回答、整體有依據、用字為台灣繁體。 */
class ReportCheckerTest {

    /** 建一個版面：Report → Section → 兩個 Paragraph。 */
    private static Map<String, Object> spec() {
        Map<String, Object> el = new LinkedHashMap<>();
        el.put("r", element("Report", Map.of("title", "北高雇主轮替照顾比较"), "s"));
        el.put("s", element("Section", Map.of("title", "以113年6月比较"), "p1", "p2"));
        el.put("p1", element("Paragraph", Map.of("text", "台湾就业与劳动力统计〔1〕，有轮替照顾计71.3%〔1〕"), (String[]) null));
        el.put("p2", element("Paragraph", Map.of("text", "因此北部较好"), (String[]) null));
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("root", "r");
        s.put("elements", el);
        return s;
    }

    private static Map<String, Object> element(String type, Map<String, Object> props, String... children) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("props", new LinkedHashMap<>(props));
        m.put("children", children == null ? new ArrayList<>() : new ArrayList<>(List.of(children)));
        return m;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> el(Map<String, Object> spec, String key) {
        return (Map<String, Object>) ((Map<String, Object>) spec.get("elements")).get(key);
    }

    @SuppressWarnings("unchecked")
    private static Object prop(Map<String, Object> spec, String key, String name) {
        return ((Map<String, Object>) el(spec, key).get("props")).get(name);
    }

    @Test
    void 文字簡轉繁_引用與數字不變() {
        Map<String, Object> s = spec();
        ReportChecker.toTraditional(s);
        assertThat(prop(s, "r", "title")).isEqualTo("北高雇主輪替照顧比較");
        assertThat(prop(s, "p1", "text")).isEqualTo("台灣就業與勞動力統計〔1〕，有輪替照顧計71.3%〔1〕");
        assertThat(el(s, "p1").get("type")).isEqualTo("Paragraph");
    }

    @Test
    void 沒有Jev只轉繁() {
        ReportChecker.Checked c = new ReportChecker(null).check(spec(), "回答", "資料", 0.5, "q");
        assertThat(c.spec()).isNotNull();
        assertThat(prop(c.spec(), "p2", "text")).isEqualTo("因此北部較好");
        assertThat(c.notes()).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void 不忠於回答的段落拿掉_用字不符記下_不另判整份依據() {
        JevClient jev = mock(JevClient.class);
        when(jev.ask(eq("report-quality"), any(), any(), anyString())).thenReturn(Map.of(
                "faithful_0", new JevAnswer.Noul(0.9), "faithful_1", new JevAnswer.Noul(0.1),
                "traditional", new JevAnswer.Noul(0.2)));
        ReportChecker.Checked c = new ReportChecker(jev).check(spec(), "回答", "資料", 0.5, "q");
        assertThat((List<String>) el(c.spec(), "s").get("children")).containsExactly("p1");
        // 依據由回答逐句判斷（AnswerSupport），報告不再加「對應度偏低」提示框
        assertThat((List<String>) el(c.spec(), "r").get("children")).hasSize(1);
        assertThat(c.notes()).anyMatch(n -> n.contains("p2")).anyMatch(n -> n.contains("繁體"))
                .noneMatch(n -> n.contains("依據"));
        org.mockito.ArgumentCaptor<Map<String, io.docrefinery.llm.jev.JevQuestion>> q =
                org.mockito.ArgumentCaptor.forClass(Map.class);
        org.mockito.Mockito.verify(jev).ask(eq("report-quality"), any(), q.capture(), anyString());
        assertThat(q.getValue()).doesNotContainKey("supported");
    }

    @Test
    void 段落全被拿掉時不採用報告() {
        JevClient jev = mock(JevClient.class);
        when(jev.ask(eq("report-quality"), any(), any(), anyString())).thenReturn(Map.of(
                "faithful_0", new JevAnswer.Noul(0.1), "faithful_1", new JevAnswer.Noul(0.1),
                "supported", new JevAnswer.Noul(0.9), "traditional", new JevAnswer.Noul(0.9)));
        assertThat(new ReportChecker(jev).check(spec(), "回答", "資料", 0.5, "q").spec()).isNull();
    }
}
