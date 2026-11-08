package io.docrefinery.api.table;

import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.ModelRole;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 表格解析方式比較實驗：LLM 讀頁面文字（文字層；掃描頁用 docling OCR 的格子文字）轉成表格 JSON，
 * 經 LLMGateway（遮罩、稽核，用量記在 ai_call_log，purpose = table-json-experiment）。只送文字，不送圖片。
 * 輸入 logs/table-compare/text.json、docling.json，輸出 logs/table-compare/llm.json（格式同 compare.py）。
 *
 * <p>用法（PowerShell 7，專案根目錄；先跑 compare.py docling 與 text）：
 * <pre>
 * $env:TABLE_JSON_EXPERIMENT = "1"
 * mvn -pl api test -Dtest=TableJsonLlmLiveTest 2>&amp;1 | Tee-Object -FilePath logs/table-json-llm.log
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "TABLE_JSON_EXPERIMENT", matches = ".+")
@SpringBootTest(properties = {"docrefinery.worker.enabled=false", "spring.task.scheduling.pool.size=1"})
class TableJsonLlmLiveTest {

    /** 提示詞：輸出固定 JSON 結構；數字照原文、不推測。 */
    static final String PROMPT = """
            以下是一頁統計報告的文字（由 PDF 文字層取出，欄位以空白分隔，千分位可能是空白，例如「6 488」代表 6488）。
            請找出頁面中的統計表，轉成 JSON，只輸出 JSON，不要其他文字：
            {"tables":[{"title":"表名","unit":"單位","header":[["第一層欄名",...],["第二層欄名",...]],"rows":[["列名","值1","值2",...]]}]}
            規則：
            - header 每一層的長度要和 rows 每一列相同；第一欄是列名，合併的欄名在每一欄重複寫。
            - 數值照原文，去掉千分位空白或逗號，不要換算、四捨五入或補值；缺值記號（-、…）照寫。
            - 分組列（只有名稱沒有數值）也要保留，數值格留空字串。
            - 只輸出頁面上看得到的內容。

            頁面文字：
            %s""";

    @Autowired
    LlmGateway gateway;

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void convertPagesToJson() throws Exception {
        Path dir = Path.of("..", "logs", "table-compare");
        JsonNode texts = json.readTree(Files.readString(dir.resolve("text.json"), StandardCharsets.UTF_8));
        JsonNode docling = json.readTree(Files.readString(dir.resolve("docling.json"), StandardCharsets.UTF_8));
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> e : texts.properties()) {
            String id = e.getKey();
            String text = e.getValue().asString();
            if (text.isBlank()) {
                // 掃描頁沒有文字層：改用 docling OCR 出來的格子文字（逐列以空白相接）
                StringBuilder sb = new StringBuilder();
                for (JsonNode t : docling.path(id).path("tables")) {
                    for (JsonNode row : t.path("grid")) {
                        List<String> cells = new ArrayList<>();
                        row.forEach(c -> cells.add(c.asString()));
                        sb.append(String.join(" ", cells)).append('\n');
                    }
                }
                text = sb.toString();
            }
            long start = System.nanoTime();
            String reply;
            String error = null;
            List<Map<String, Object>> tables = new ArrayList<>();
            try {
                reply = gateway.text(ModelRole.EXTRACTION, "table-json-experiment", PROMPT.replace("%s", text),
                        "table-compare:" + id);
                tables = parse(reply);
            } catch (RuntimeException ex) {
                error = ex.getClass().getSimpleName() + ": " + ex.getMessage();
            }
            double secs = (System.nanoTime() - start) / 1e9;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("seconds", Math.round(secs * 10) / 10.0);
            r.put("tables", tables);
            r.put("error", error);
            out.put(id, r);
            System.out.printf("LLM %s: %.1fs, %d 張表%s%n", id, secs, tables.size(), error == null ? "" : " " + error);
        }
        Files.writeString(dir.resolve("llm.json"), json.writerWithDefaultPrettyPrinter().writeValueAsString(out),
                StandardCharsets.UTF_8);
    }

    @Autowired
    io.docrefinery.llm.chat.AuditingChatModel chatModel;

    /** 看圖版提示詞：輸出格式與文字版相同。 */
    static final String IMAGE_PROMPT = """
            這張圖片是一張統計表（可能是掃描檔）。請把它轉成 JSON，只輸出 JSON，不要其他文字：
            {"tables":[{"title":"表名","unit":"單位","header":[["第一層欄名",...],["第二層欄名",...]],"rows":[["列名","值1","值2",...]]}]}
            規則：
            - header 每一層的長度要和 rows 每一列相同；第一欄是列名，合併的欄名在每一欄重複寫。
            - 數值照圖上的字，去掉千分位空白或逗號，不要換算、四捨五入或補值；缺值記號（-、…）照寫。
            - 分組列（只有名稱沒有數值）也要保留，數值格留空字串。
            - 只輸出圖上看得到的內容，看不清楚的字照最可能的寫，不要編造整列。""";

    /**
     * 看圖版（使用者 2026-11-08 核可的實驗：只送 logs/table-compare/img 的 5 張表格截圖）。
     * 經 AuditingChatModel（稽核只記文字提示詞，不存圖片），輸出 llm-image.json。
     */
    @Test
    void convertTableImagesToJson() throws Exception {
        Path dir = Path.of("..", "logs", "table-compare");
        Map<String, Object> out = new LinkedHashMap<>();
        try (var files = Files.list(dir.resolve("img"))) {
            for (Path img : files.filter(p -> p.toString().endsWith(".png")).sorted().toList()) {
                String id = img.getFileName().toString().replace(".png", "");
                byte[] bytes = Files.readAllBytes(img);
                var media = new org.springframework.ai.content.Media(org.springframework.util.MimeTypeUtils.IMAGE_PNG,
                        new org.springframework.core.io.ByteArrayResource(bytes));
                var message = org.springframework.ai.chat.messages.UserMessage.builder()
                        .text(IMAGE_PROMPT + "\n（圖片 SHA-256：" + sha256(bytes) + "）").media(media).build();
                long start = System.nanoTime();
                String error = null;
                List<Map<String, Object>> tables = new ArrayList<>();
                try {
                    String reply = io.docrefinery.llm.chat.AiCallContext.call("table-json-image-experiment",
                            "table-compare:" + id, () -> chatModel.call(
                                    new org.springframework.ai.chat.prompt.Prompt(message)).getResult().getOutput()
                                    .getText());
                    tables = parse(reply);
                } catch (RuntimeException ex) {
                    error = ex.getClass().getSimpleName() + ": " + ex.getMessage();
                }
                double secs = (System.nanoTime() - start) / 1e9;
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("seconds", Math.round(secs * 10) / 10.0);
                r.put("tables", tables);
                r.put("error", error);
                out.put(id, r);
                System.out.printf("LLM-IMG %s: %.1fs, %d 張表%s%n", id, secs, tables.size(),
                        error == null ? "" : " " + error);
            }
        }
        Files.writeString(dir.resolve("llm-image.json"),
                json.writerWithDefaultPrettyPrinter().writeValueAsString(out), StandardCharsets.UTF_8);
    }

    @Autowired
    java.util.function.Supplier<io.docrefinery.llm.audit.RetryPolicy> retry;
    @Autowired
    io.docrefinery.api.config.AiProperties ai;

    /**
     * 推理強度比較：以正式流程的提示詞（LlmTableRebuilder），依環境變數 TABLE_EFFORTS（例如 minimal,low,high）
     * 各跑一次讀文字與看圖，輸出 llm-text-{強度}.json、llm-image-{強度}.json（稽核 purpose：table-effort-…）。
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "TABLE_EFFORTS", matches = ".+")
    void compareReasoningEfforts() throws Exception {
        Path dir = Path.of("..", "logs", "table-compare");
        JsonNode texts = json.readTree(Files.readString(dir.resolve("text.json"), StandardCharsets.UTF_8));
        JsonNode docling = json.readTree(Files.readString(dir.resolve("docling.json"), StandardCharsets.UTF_8));
        for (String effort : System.getenv("TABLE_EFFORTS").split(",")) {
            LlmGateway g = new LlmGateway(chatModel, new io.docrefinery.llm.chat.LlmSettings(ai.llm().model(),
                    Map.of(ModelRole.EXTRACTION, effort.strip()), ai.llm().timeout()), retry.get(), null);
            Map<String, Object> textOut = new LinkedHashMap<>();
            Map<String, Object> imageOut = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> e : texts.properties()) {
                String id = e.getKey();
                String text = e.getValue().asString();
                if (text.isBlank()) {
                    text = ocrText(docling.path(id));
                }
                String prompt = io.docrefinery.pipeline.table.LlmTableRebuilder.TEXT_PROMPT + text;
                textOut.put(id, timed(() -> g.text(ModelRole.EXTRACTION, "table-effort-text-" + effort, prompt,
                        "table-compare:" + id)));
                byte[] png = Files.readAllBytes(dir.resolve("img").resolve(id + ".png"));
                imageOut.put(id, timed(() -> g.textWithImage(ModelRole.EXTRACTION, "table-effort-image-" + effort,
                        io.docrefinery.pipeline.table.LlmTableRebuilder.IMAGE_PROMPT, png, "image/png",
                        "table-compare:" + id)));
                System.out.printf("EFFORT %s %s 文字 %ss 看圖 %ss%n", effort, id,
                        ((Map<?, ?>) textOut.get(id)).get("seconds"), ((Map<?, ?>) imageOut.get(id)).get("seconds"));
            }
            Files.writeString(dir.resolve("llm-text-" + effort + ".json"),
                    json.writerWithDefaultPrettyPrinter().writeValueAsString(textOut), StandardCharsets.UTF_8);
            Files.writeString(dir.resolve("llm-image-" + effort + ".json"),
                    json.writerWithDefaultPrettyPrinter().writeValueAsString(imageOut), StandardCharsets.UTF_8);
        }
    }

    /** 圖表轉數據實驗的提示詞（一張圖可能有多個圖表，也可能根本不是數據圖）。 */
    static final String CHART_PROMPT = """
            這張圖片是 PDF 中被判定為圖表的區塊。請判斷它是否為呈現統計數據的圖表（長條圖、折線圖、圓餅圖等），
            若是，把圖上的數據轉成表格。只輸出 JSON，不要其他文字：
            {"isDataChart":true,"valuesLabeled":true,"charts":[{"title":"圖名","unit":"單位","header":[["項目","系列1",...]],"rows":[["類別","值1",...]]}]}
            規則：
            - 不是數據圖（例如工程圖、流程圖、照片）：{"isDataChart":false,"charts":[]}。
            - 一張圖片裡有幾個圖表就輸出幾個 charts。
            - valuesLabeled：圖上有直接標出數值為 true；需要從座標軸估讀為 false。
            - 數值照圖上的字，不要換算；估讀時取最接近的數值。""";

    /** 圖表轉數據實驗：logs/table-compare/charts.json 的 4 張圖（3 張政府統計圖、1 張被誤判的專利圖）。 */
    @Test
    @EnabledIfEnvironmentVariable(named = "CHART_EXPERIMENT", matches = ".+")
    void chartsToJson() throws Exception {
        Path dir = Path.of("..", "logs", "table-compare");
        JsonNode charts = json.readTree(Files.readString(dir.resolve("charts.json"), StandardCharsets.UTF_8));
        Map<String, Object> out = new LinkedHashMap<>();
        for (JsonNode c : charts) {
            String pdf = c.path("pdf").asString();
            Path file = Files.exists(Path.of("..", "samples", "raw", pdf)) ? Path.of("..", "samples", "raw", pdf)
                    : Path.of("..", "samples", "raw", "gov", pdf);
            JsonNode b = c.path("bbox");
            byte[] png;
            try (io.docrefinery.adapters.pdf.PdfRegions r = io.docrefinery.adapters.pdf.PdfRegions.open(
                    Files.readAllBytes(file))) {
                png = r.cropPng(c.path("page").asInt(), new io.docrefinery.core.doc.BBox(b.path("x0").asDouble(),
                        b.path("y0").asDouble(), b.path("x1").asDouble(), b.path("y1").asDouble()), 1568, 0.01);
            }
            Files.write(dir.resolve("img").resolve("chart-" + pdf + "-" + c.path("page").asInt() + ".png"), png);
            long start = System.nanoTime();
            String reply = gateway.textWithImage(ModelRole.EXTRACTION, "chart-json-experiment", CHART_PROMPT, png,
                    "image/png", "chart-compare:" + pdf);
            double secs = (System.nanoTime() - start) / 1e9;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("seconds", Math.round(secs * 10) / 10.0);
            r.put("reply", reply);
            r.put("innerTexts", c.path("innerTexts"));
            out.put(pdf + "#" + c.path("page").asInt(), r);
            System.out.printf("CHART %s p%d %.1fs%n", pdf, c.path("page").asInt(), secs);
        }
        Files.writeString(dir.resolve("charts-llm.json"), json.writerWithDefaultPrettyPrinter().writeValueAsString(out),
                StandardCharsets.UTF_8);
    }

    /** 呼叫並計時，回傳 compare.py 的格式。 */
    private Map<String, Object> timed(java.util.function.Supplier<String> call) {
        long start = System.nanoTime();
        String error = null;
        List<Map<String, Object>> tables = new ArrayList<>();
        try {
            tables = parse(call.get());
        } catch (RuntimeException ex) {
            error = ex.getClass().getSimpleName() + ": " + ex.getMessage();
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("seconds", Math.round((System.nanoTime() - start) / 1e8) / 10.0);
        r.put("tables", tables);
        r.put("error", error);
        return r;
    }

    /** 掃描頁：docling OCR 的格子文字（逐列以空白相接）。 */
    private static String ocrText(JsonNode doclingCase) {
        StringBuilder sb = new StringBuilder();
        for (JsonNode t : doclingCase.path("tables")) {
            for (JsonNode row : t.path("grid")) {
                List<String> cells = new ArrayList<>();
                row.forEach(c -> cells.add(c.asString()));
                sb.append(String.join(" ", cells)).append('\n');
            }
        }
        return sb.toString();
    }

    private static String sha256(byte[] bytes) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    /** 回覆的 JSON（可能包在 ```json 區塊）→ compare.py 的格式：header 列數 + 網格。 */
    private List<Map<String, Object>> parse(String reply) {
        String s = reply.strip();
        int a = s.indexOf('{');
        int b = s.lastIndexOf('}');
        JsonNode root = json.readTree(s.substring(a, b + 1));
        List<Map<String, Object>> out = new ArrayList<>();
        // 正式流程的提示詞只要一張表（沒有 tables 陣列）
        List<JsonNode> list = new ArrayList<>();
        if (root.has("tables")) {
            root.path("tables").forEach(list::add);
        } else {
            list.add(root);
        }
        for (JsonNode t : list) {
            List<List<String>> grid = new ArrayList<>();
            for (JsonNode h : t.path("header")) {
                grid.add(strings(h));
            }
            int header = grid.size();
            for (JsonNode r : t.path("rows")) {
                grid.add(strings(r));
            }
            int width = grid.stream().mapToInt(List::size).max().orElse(0);
            grid.forEach(r -> {
                while (r.size() < width) {
                    r.add("");
                }
            });
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("header", Math.max(1, header));
            m.put("grid", grid);
            m.put("title", t.path("title").asString(""));
            out.add(m);
        }
        return out;
    }

    private static List<String> strings(JsonNode arr) {
        List<String> out = new ArrayList<>();
        arr.forEach(c -> out.add(c.isNull() ? "" : c.asString()));
        return out;
    }
}
