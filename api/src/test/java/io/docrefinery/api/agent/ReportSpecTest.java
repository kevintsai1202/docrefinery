package io.docrefinery.api.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.pipeline.retrieval.RetrievalModels;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 圖文報告版面驗證：只留目錄內元件與根可達的元素；圖表、關鍵數字、表格的數值須出現在引用資料中，
 * 不通過的拿掉；圖片只能引用圖片切塊；根不是 Report 或沒有內容時整份不採用。
 */
class ReportSpecTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 〔1〕表格切塊（有 30,302 與 71.3）、〔2〕圖片切塊、〔3〕文字。 */
    private static final List<RetrievalModels.Context> CONTEXTS = List.of(
            new RetrievalModels.Context("CHUNK", UUID.randomUUID(), "a.pdf", 3, 3, "表2", "臺北市｜30,302 人｜71.3%\n高雄市｜16,755 人｜65.4%",
                    40, UUID.randomUUID(), "TABLE", List.of("#/tables/1")),
            new RetrievalModels.Context("CHUNK", UUID.randomUUID(), "a.pdf", 4, 4, "圖1", "圖：流程示意", 10,
                    UUID.randomUUID(), "IMAGE", List.of("#/pictures/0")),
            new RetrievalModels.Context("DOCUMENT_DIGEST", UUID.randomUUID(), "b.pdf", 1, 9, "摘要", "整體下降 2.1 個百分點", 20));

    private static JsonNode spec(String elements) {
        return JSON.readTree("{\"root\":\"r\",\"elements\":{" + elements + "}}");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> elements(ReportSpec.Result r) {
        return (Map<String, Object>) ((Map<String, Object>) r.spec()).get("elements");
    }

    @Test
    void keepsVerifiedChartAndDropsFabricatedNumbers() {
        ReportSpec.Result r = ReportSpec.validate(spec("""
                "r":{"type":"Report","props":{"title":"雇主輪替照顧"},"children":["s"]},
                "s":{"type":"Section","props":{"title":"兩市比較"},"children":["p","c1","c2","k"]},
                "p":{"type":"Paragraph","props":{"text":"臺北市較高〔1〕〔9〕。"},"children":[]},
                "c1":{"type":"Chart","props":{"title":"有輪替照顧比率","kind":"bar","unit":"%","categories":["臺北市","高雄市"],
                      "series":[{"name":"比率","values":[71.3,65.4]}],"source":[1]},"children":[]},
                "c2":{"type":"Chart","props":{"title":"捏造","kind":"line","unit":null,"categories":["a","b"],
                      "series":[{"name":"x","values":[12.5,13]}],"source":[1]},"children":[]},
                "k":{"type":"KeyFigures","props":{"items":[{"label":"臺北市雇主","value":30302,"unit":"人","source":1},
                      {"label":"假的","value":99999,"unit":"人","source":1}]},"children":[]}
                """), CONTEXTS);

        Map<String, Object> el = elements(r);
        assertThat(el).containsKeys("r", "s", "p", "c1", "k").doesNotContainKey("c2");
        assertThat(r.dropped()).anySatisfy(d -> assertThat(d).contains("c2"));
        // 關鍵數字只留驗證過的一項
        assertThat(el.get("k").toString()).contains("30302").doesNotContain("99999");
        // 段落中不存在的引用編號拿掉
        assertThat(el.get("p").toString()).contains("〔1〕").doesNotContain("〔9〕");
        // 被拿掉的子元素不留在 children
        assertThat(el.get("s").toString()).doesNotContain("c2");
    }

    @Test
    void figureOnlyFromImageChunksAndTableNumbersVerified() {
        ReportSpec.Result r = ReportSpec.validate(spec("""
                "r":{"type":"Report","props":{"title":"t","summary":null},"children":["f1","f2","t1","t2","x"]},
                "f1":{"type":"Figure","props":{"source":2,"caption":"流程"},"children":[]},
                "f2":{"type":"Figure","props":{"source":1,"caption":"表格不是圖"},"children":[]},
                "t1":{"type":"DataTable","props":{"title":"人數","columns":["地區","人數"],"rows":[["臺北市","30,302"],["高雄市","16755"]],"source":[1]},"children":[]},
                "t2":{"type":"DataTable","props":{"title":"錯","columns":["地區","人數"],"rows":[["臺北市","1"]],"source":[1]},"children":[]},
                "x":{"type":"Script","props":{},"children":[]}
                """), CONTEXTS);

        assertThat(elements(r)).containsKeys("r", "f1", "t1").doesNotContainKeys("f2", "t2", "x");
    }

    @Test
    void rejectsWholeSpecWhenRootInvalidOrEmpty() {
        assertThat(ReportSpec.validate(spec("""
                "r":{"type":"Section","props":{"title":"t"},"children":[]}"""), CONTEXTS).spec()).isNull();
        assertThat(ReportSpec.validate(spec("""
                "r":{"type":"Report","props":{"title":"t"},"children":["c"]},
                "c":{"type":"Chart","props":{"title":"假","kind":"bar","categories":["a"],"series":[{"name":"x","values":[5]}],"source":[3]},"children":[]}
                """), CONTEXTS).spec()).as("驗證後沒有內容").isNull();
        assertThat(ReportSpec.validate(JSON.readTree("{\"elements\":{}}"), CONTEXTS).spec()).isNull();
    }

    @Test
    void numbersMatchIgnoringThousandsSeparatorsAndTrailingZeros() {
        assertThat(ReportSpec.numbers("共 1,234.50 元、成長 2.1%、-3 人")).contains(
                new java.math.BigDecimal("1234.5"), new java.math.BigDecimal("2.1"), new java.math.BigDecimal("-3"));
    }

    @Test
    void 新元件的數字也要出現在引用資料_衍生值由畫面算() {
        ReportSpec.Result r = ReportSpec.validate(spec("""
                "r":{"type":"Report","props":{"title":"新元件"},"children":["s"]},
                "s":{"type":"Section","props":{"title":"數字"},"children":["d1","d2","rk","hm","hm2","q1","q2","hl"]},
                "d1":{"type":"Delta","props":{"label":"比率","before":{"label":"高雄","value":65.4},"after":{"label":"臺北","value":71.3},"unit":"%","source":1},"children":[]},
                "d2":{"type":"Delta","props":{"label":"捏造","before":{"label":"a","value":10},"after":{"label":"b","value":71.3},"unit":"%","source":1},"children":[]},
                "rk":{"type":"Ranking","props":{"title":"人數","unit":"人","items":[{"label":"臺北市","value":30302},{"label":"高雄市","value":16755}],"source":[1]},"children":[]},
                "hm":{"type":"Heatmap","props":{"title":"熱度","unit":"%","rows":["臺北市","高雄市"],"columns":["比率"],"values":[[71.3],[65.4]],"source":[1]},"children":[]},
                "hm2":{"type":"Heatmap","props":{"title":"捏造","unit":"%","rows":["a"],"columns":["b"],"values":[[1.5]],"source":[1]},"children":[]},
                "q1":{"type":"Quote","props":{"text":"整體下降 2.1 個百分點","source":3},"children":[]},
                "q2":{"type":"Quote","props":{"text":"沒有這句話","source":3},"children":[]},
                "hl":{"type":"Highlights","props":{"items":[{"title":"重點","text":"臺北市較高〔1〕"}]},"children":[]}
                """), CONTEXTS);
        Map<String, Object> el = elements(r);
        assertThat(el).containsKeys("d1", "rk", "hm", "q1", "hl").doesNotContainKeys("d2", "hm2", "q2");
    }

    @Test
    void 多欄與投影片頁的子元素繼續驗證() {
        ReportSpec.Result r = ReportSpec.validate(spec("""
                "r":{"type":"Report","props":{"title":"版面"},"children":["sl"]},
                "sl":{"type":"Slide","props":{"title":"一頁","layout":"two-column","transition":"fade"},"children":["c"]},
                "c":{"type":"Columns","props":{"count":2},"children":["p","bad"]},
                "p":{"type":"Paragraph","props":{"text":"文字"},"children":[]},
                "bad":{"type":"Gauge","props":{"label":"x","value":12.5,"max":100,"unit":"%","source":1},"children":[]}
                """), CONTEXTS);
        Map<String, Object> el = elements(r);
        assertThat(el).containsKeys("sl", "c", "p").doesNotContainKey("bad");
        assertThat(el.get("c").toString()).contains("p").doesNotContain("bad");
    }

    @Test
    void 元件清單與前端產生的規則檔一致() {
        assertThat(ReportSpec.TYPES).hasSize(24).contains("Delta", "Heatmap", "RegionMap", "Slide", "SourceList");
    }
}
