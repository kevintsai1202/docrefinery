package io.docrefinery.pipeline.table;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 表格 LLM 重建：資料取自 2026-11-08 實驗（cases.json：docling 網格、LLM 回覆、頁面文字層）。
 * B（合併欄名，docling 整列一致 76%）、C（年份黏數值）讀文字通過；漏列、抄錯退回 docling；
 * D（掃描）看圖並與 OCR 比對。
 */
class LlmTableRebuilderTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode CASES = load();
    private final LlmTableRebuilder rebuilder = new LlmTableRebuilder();

    private static final LlmTableRebuilder.Options TEXT_SCAN_IMAGE =
            new LlmTableRebuilder.Options(LlmTableRebuilder.Mode.TEXT_SCAN_IMAGE, 0.95, 0.7);

    @Test
    void textModeAcceptsVerifiedRebuild() {
        for (String id : List.of("B", "C")) {
            LlmTableRebuilder.Result r = rebuilder.rebuild(docling(id), source(id), llm(reply(id)), TEXT_SCAN_IMAGE,
                    "t");

            assertThat(r.needsReview()).as(id).isFalse();
            assertThat(r.issue()).as(id).contains("讀文字").contains("100%");
            // 表頭標成 columnHeader、第一欄有列名（C 的年份列名不再消失）
            assertThat(r.table().cells().stream().filter(TableCell::columnHeader).count()).as(id).isPositive();
            assertThat(r.table().grid()[r.table().numRows() - 1][0]).as(id).isNotBlank();
        }
    }

    @Test
    void droppedRowsFallBackToDocling() {
        JsonNode reply = JSON.readTree(reply("B"));
        List<JsonNode> rows = new ArrayList<>();
        reply.path("rows").forEach(rows::add);
        String truncated = JSON.writeValueAsString(java.util.Map.of("header", reply.path("header"),
                "rows", rows.subList(0, rows.size() / 2)));
        TableBlock original = docling("B");

        LlmTableRebuilder.Result r = rebuilder.rebuild(original, source("B"), llm(truncated), TEXT_SCAN_IMAGE, "t");

        assertThat(r.table()).isSameAs(original);
        assertThat(r.needsReview()).isTrue();
        assertThat(r.issue()).contains("未通過驗證").contains("涵蓋");
    }

    @Test
    void miscopiedNumbersFallBackToDocling() {
        // 每列第二個數值都改掉：整列與原文一致的比例掉到門檻以下
        String wrong = reply("B").replaceAll("\"(\\d{3,})\"", "\"$1" + "9\"");
        TableBlock original = docling("B");

        LlmTableRebuilder.Result r = rebuilder.rebuild(original, source("B"), llm(wrong), TEXT_SCAN_IMAGE, "t");

        assertThat(r.table()).isSameAs(original);
        assertThat(r.issue()).contains("未通過驗證");
    }

    @Test
    void scannedPageUsesImageAndComparesWithOcr() {
        List<String> calls = new ArrayList<>();
        LlmTableRebuilder.Llm llm = new LlmTableRebuilder.Llm() {
            @Override
            public String text(String prompt, String correlationId) {
                calls.add("text");
                return reply("D");
            }

            @Override
            public String image(String prompt, byte[] png, String correlationId) {
                calls.add("image");
                return reply("D");
            }
        };

        LlmTableRebuilder.Result r = rebuilder.rebuild(docling("D"), source("D"), llm, TEXT_SCAN_IMAGE, "t");

        assertThat(calls).containsExactly("image");
        assertThat(r.issue()).contains("看圖").contains("與 OCR 一致");
        assertThat(r.needsReview()).isFalse();
        // 只讀文字的模式：掃描頁沿用 docling，不呼叫 LLM
        assertThat(rebuilder.rebuild(docling("D"), source("D"), llm,
                new LlmTableRebuilder.Options(LlmTableRebuilder.Mode.TEXT, 0.95, 0.7), "t")).isNull();
        assertThat(calls).containsExactly("image");
    }

    @Test
    void offModeDoesNothing() {
        assertThat(rebuilder.rebuild(docling("B"), source("B"), llm(reply("B")),
                new LlmTableRebuilder.Options(LlmTableRebuilder.Mode.OFF, 0.95, 0.7), "t")).isNull();
    }

    @Test
    void unparsableReplyKeepsDoclingForReview() {
        TableBlock original = docling("B");

        LlmTableRebuilder.Result r = rebuilder.rebuild(original, source("B"), llm("抱歉，無法辨識"), TEXT_SCAN_IMAGE,
                "t");

        assertThat(r.table()).isSameAs(original);
        assertThat(r.needsReview()).isTrue();
        assertThat(r.issue()).contains("失敗");
    }

    /** 範圍內的表頭行也有數字（年齡級距、年份）：數字出現在重建的表頭就算涵蓋，不誤判漏列。 */
    @Test
    void numericHeaderLinesCountAsCovered() {
        List<String> lines = List.of("項目 15~24歲 25~29歲 30~34歲", "總計 1 594 754 840", "男 754 400 354");
        String reply = """
                {"header":[["項目","15~24歲","25~29歲","30~34歲"]],"rows":[["總計","1594","754","840"],["男","754","400","354"]]}""";
        LlmTableRebuilder.Source src = fixed(lines);

        LlmTableRebuilder.Result r = rebuilder.rebuild(table(lines), src, llm(reply), TEXT_SCAN_IMAGE, "t");

        assertThat(r.needsReview()).isFalse();
        assertThat(r.issue()).contains("100%");
    }

    /** 回覆不是合法 JSON：附上錯誤再問一次。 */
    @Test
    void invalidJsonIsRetriedOnce() {
        List<String> lines = List.of("項目 男 女", "總計 1 594 754", "青年 840 354");
        List<String> prompts = new ArrayList<>();
        LlmTableRebuilder.Llm llm = new LlmTableRebuilder.Llm() {
            @Override
            public String text(String prompt, String correlationId) {
                prompts.add(prompt);
                return prompts.size() == 1 ? "{\"header\":[[\"項目\"}]" : """
                        {"header":[["項目","男","女"]],"rows":[["總計","1594","754"],["青年","840","354"]]}""";
            }

            @Override
            public String image(String prompt, byte[] png, String correlationId) {
                throw new AssertionError();
            }
        };

        LlmTableRebuilder.Result r = rebuilder.rebuild(table(lines), fixed(lines), llm, TEXT_SCAN_IMAGE, "t");

        assertThat(prompts).hasSize(2);
        assertThat(prompts.get(1)).contains("不是合法的 JSON");
        assertThat(r.needsReview()).isFalse();
    }

    private static LlmTableRebuilder.Source fixed(List<String> lines) {
        return new LlmTableRebuilder.Source() {
            @Override
            public List<String> lines(int pageNo, BBox box) {
                return lines;
            }

            @Override
            public List<String> pageLines(int pageNo) {
                return lines;
            }

            @Override
            public byte[] crop(int pageNo, BBox box) {
                return new byte[] {1};
            }
        };
    }

    /** 文字行 → 一欄一字詞的 docling 表（只用來判斷有文字層）。 */
    private static TableBlock table(List<String> lines) {
        List<TableCell> cells = new ArrayList<>();
        for (int r = 0; r < lines.size(); r++) {
            cells.add(new TableCell(r, 0, 1, 1, lines.get(r), r == 0, false));
        }
        return new TableBlock("t", 1, new BBox(0.1, 0.1, 0.9, 0.9), false, lines.size(), 1, cells, null, null);
    }

    // ---------- 測試資料 ----------

    private static JsonNode load() {
        try (InputStream in = LlmTableRebuilderTest.class.getResourceAsStream("/table-llm/cases.json")) {
            return JSON.readTree(in);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String reply(String id) {
        return CASES.path(id).path("reply").asString();
    }

    /** docling 網格 → TableBlock（表頭列標 columnHeader）。 */
    private static TableBlock docling(String id) {
        JsonNode d = CASES.path(id).path("docling");
        int header = d.path("header").asInt();
        List<TableCell> cells = new ArrayList<>();
        int r = 0;
        int width = 0;
        for (JsonNode row : d.path("grid")) {
            int c = 0;
            for (JsonNode cell : row) {
                cells.add(new TableCell(r, c, 1, 1, cell.asString(), r < header, c == 0 && r >= header));
                c++;
            }
            width = Math.max(width, c);
            r++;
        }
        return new TableBlock("#/tables/0", 1, new BBox(0.1, 0.1, 0.9, 0.9), false, r, width, cells, null, null);
    }

    /** 範圍文字與整頁文字都用實驗的頁面文字層；掃描頁沒有文字層。 */
    private static LlmTableRebuilder.Source source(String id) {
        List<String> lines = CASES.path(id).path("pageText").asString().lines().toList();
        return new LlmTableRebuilder.Source() {
            @Override
            public List<String> lines(int pageNo, BBox box) {
                return lines;
            }

            @Override
            public List<String> pageLines(int pageNo) {
                return lines;
            }

            @Override
            public byte[] crop(int pageNo, BBox box) {
                return new byte[] {1};
            }
        };
    }

    private static LlmTableRebuilder.Llm llm(String reply) {
        return new LlmTableRebuilder.Llm() {
            @Override
            public String text(String prompt, String correlationId) {
                return reply;
            }

            @Override
            public String image(String prompt, byte[] png, String correlationId) {
                return reply;
            }
        };
    }
}
