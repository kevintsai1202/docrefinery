package io.docrefinery.pipeline.table;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.ImageBlock;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 圖表轉數據：資料取自 2026-11-08 實驗（charts.json：圖片分類、圖內文字、LLM 回覆）。
 * 有標數值的長條圖與圖內文字一致 → 不需待審；一張圖兩個圓餅圖 → 兩張表；專利工程圖 → 低信心不送、送了也回「不是數據圖」。
 */
class ChartTableExtractorTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode CASES = load();
    private static final ChartTableExtractor.Options OPTIONS = new ChartTableExtractor.Options(0.5, 0.9);
    private final ChartTableExtractor extractor = new ChartTableExtractor();

    @Test
    void labeledBarChartMatchesInnerTexts() {
        for (String id : List.of("youth", "disabled")) {
            List<ChartTableExtractor.Chart> charts = extractor.extract(image(id), crop(), llm(reply(id)), OPTIONS,
                    "t");

            assertThat(charts).as(id).hasSize(1);
            assertThat(charts.getFirst().needsReview()).as(id).isFalse();
            assertThat(charts.getFirst().table().cells().stream().anyMatch(c -> c.columnHeader())).as(id).isTrue();
            assertThat(charts.getFirst().table().caption()).as(id).contains("單位：%");
            // 圖說沒有圖名（「（長條圖）…」或只有期間）時用 LLM 的圖名
            assertThat(charts.getFirst().table().caption()).as(id).isNotBlank();
        }
    }

    @Test
    void twoPiesInOneImageBecomeTwoTables() {
        List<ChartTableExtractor.Chart> charts = extractor.extract(image("pie"), crop(), llm(reply("pie")), OPTIONS,
                "t");

        assertThat(charts).hasSize(2);
        assertThat(charts).extracting(c -> c.table().id()).containsExactly("#/pictures/0#1", "#/pictures/0#2");
        // 「65.10%」去掉百分比符號，數值才解析得了，也不會被當成表頭
        assertThat(charts.getFirst().table().grid()[1][1]).isEqualTo("65.10");
        assertThat(charts.getFirst().table().caption()).contains("單位：%");
        // 圖說有「圖1 … 圖2 …」時依序採用圖說的標題（LLM 看圖可能讀錯字，例如「失業者」讀成「失業青」）
        assertThat(charts.get(0).table().caption()).startsWith("圖1 失業者曾遇就業機會卻未接受之主要原因");
        assertThat(charts.get(1).table().caption()).startsWith("圖2 失業者未遇就業機會之主要原因");
    }

    @Test
    void patentDrawingIsSkipped() {
        List<String> calls = new ArrayList<>();
        ChartTableExtractor.Llm counting = (prompt, png, corr) -> {
            calls.add(prompt);
            return reply("patent");
        };

        // 分類信心 0.27 低於下限：不送 LLM
        assertThat(extractor.extract(image("patent"), crop(), counting, OPTIONS, "t")).isEmpty();
        assertThat(calls).isEmpty();
        // 即使送了，LLM 回「不是數據圖」也不產生表格
        assertThat(extractor.extract(image("patent"), crop(), counting, new ChartTableExtractor.Options(0.0, 0.9),
                "t")).isEmpty();
        assertThat(calls).hasSize(1);
    }

    @Test
    void estimatedValuesNeedReview() {
        String estimated = reply("youth").replace("\"valuesLabeled\":true", "\"valuesLabeled\":false");

        ChartTableExtractor.Chart chart = extractor.extract(image("youth"), crop(), llm(estimated), OPTIONS, "t")
                .getFirst();

        assertThat(chart.needsReview()).isTrue();
        assertThat(chart.issue()).contains("估讀");
    }

    @Test
    void mismatchWithInnerTextsNeedsReview() {
        String wrong = reply("youth").replace("26.9", "62.9").replace("73.1", "37.1");

        ChartTableExtractor.Chart chart = extractor.extract(image("youth"), crop(), llm(wrong), OPTIONS, "t")
                .getFirst();

        assertThat(chart.needsReview()).isTrue();
        assertThat(chart.issue()).contains("一致");
    }

    // ---------- 測試資料 ----------

    private static JsonNode load() {
        try (InputStream in = ChartTableExtractorTest.class.getResourceAsStream("/table-llm/charts.json")) {
            return JSON.readTree(in);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String reply(String id) {
        return CASES.path(id).path("reply").asString();
    }

    private static ImageBlock image(String id) {
        JsonNode c = CASES.path(id);
        List<String> inner = new ArrayList<>();
        c.path("innerTexts").forEach(x -> inner.add(x.asString()));
        return new ImageBlock(c.path("id").asString(), c.path("page").asInt(), new BBox(0.1, 0.1, 0.9, 0.5), false,
                "image/png", null, "key", c.path("caption").asString(), inner, c.path("cls").asString(),
                c.path("conf").asDouble());
    }

    private static ChartTableExtractor.Source crop() {
        return (page, box) -> new byte[] {1};
    }

    private static ChartTableExtractor.Llm llm(String reply) {
        return (prompt, png, corr) -> reply;
    }
}
