package io.docrefinery.api.index;

import io.docrefinery.api.config.AiProperties;
import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.core.embedding.TextEmbedder;
import io.docrefinery.llm.audit.CorrelationIds;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.pipeline.digest.CachedDigestCalls;
import io.docrefinery.pipeline.digest.DigestOptions;
import io.docrefinery.pipeline.digest.DigestPrompts;
import io.docrefinery.pipeline.digest.DocumentDigester;
import io.docrefinery.pipeline.digest.FullTableContent;
import io.docrefinery.pipeline.digest.JevDigestJudge;
import io.docrefinery.storage.ai.AiResultCacheStore;
import io.docrefinery.storage.chunk.ChunkDigestStore;
import io.docrefinery.storage.chunk.ChunkDigestStore.DigestChunk;
import io.docrefinery.storage.chunk.ChunkDigestStore.DigestRow;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 摘要提示詞實驗（實際呼叫 LLM 與 Jev，經 LLMGateway 遮罩與稽核）：對指定文件的每個章節，
 * 比較「輸入（表格只有結構／含數值）× 提示詞（V1／V2／V2＋領域補充）」的第一版品質（不重寫），
 * 結果寫到 logs/digest-experiment.md。不寫入摘要表。
 *
 * <p>用法（PowerShell 7，專案根目錄；需 .env 的 LLM、Jev、Voyage 金鑰與本機資料庫）：
 * <pre>
 * $env:DIGEST_EXPERIMENT = "taichung-111-family-income-excerpt.pdf,dgbas-112-family-income-excerpt.pdf"
 * mvn -pl api test -Dtest=DigestPromptLiveTest 2>&amp;1 | Tee-Object -FilePath logs/digest-experiment.log
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "DIGEST_EXPERIMENT", matches = ".+")
@SpringBootTest(
        properties = {"docrefinery.worker.enabled=false", "spring.task.scheduling.pool.size=1"})
class DigestPromptLiveTest {

    /** 政府統計領域補充（實驗用；之後可改放設定）。 */
    static final String GOV_HINT = """
            這是政府統計報告。請特別注意：
            - 期間：民國年與西元年照原文，註明調查時點（例如 5 月、年底）。
            - 單位：千人、萬人、%、新臺幣元／千元、百分點，數字與單位一起寫。
            - 分組維度：地區（縣市、區域）、性別、年齡、教育程度、行業、職業、所得五等分位、家庭型態等，寫出分組名稱與各組數值。
            - 區分總計與細項；比率要寫清楚分母（例如占總就業人數）。""";

    @Autowired
    ChunkDigestStore digests;
    @Autowired
    ParsedDocumentRepository parsed;
    @Autowired
    LlmGateway gateway;
    @Autowired
    JevClient jev;
    @Autowired
    TextEmbedder embedder;
    @Autowired
    RuntimeSettings settings;
    @Autowired
    AiProperties ai;
    @Autowired
    AiResultCacheStore cacheStore;
    @Autowired
    JdbcClient jdbc;

    /** 一個變體：名稱、是否用含數值的表格、提示詞。 */
    record Variant(String name, boolean fullTables, DigestPrompts prompts) {
    }

    @Test
    void compareVariants() throws IOException {
        // 第二輪（2026-11-08）：第一輪 A 結構＋V1、C／D V2 的結果見提交訊息；這輪比較 V1 與 V3（摘要而非轉錄）
        List<Variant> variants = List.of(
                new Variant("B 含數值＋V1", true, DigestPrompts.V1),
                new Variant("E 含數值＋V3", true, DigestPrompts.V3),
                new Variant("F 含數值＋V3＋政府統計補充", true, DigestPrompts.V3.withDomainHint(GOV_HINT)));
        CachedDigestCalls.Cache cache = CachedDigestCalls.of(cacheStore, Clock.systemUTC());
        // 不重寫：比較第一版品質
        DigestOptions base = settings.digestOptions();
        DigestOptions options = new DigestOptions(base.sectionDepth(), base.maxInputChars(), base.minSourceChars(),
                base.concurrency(), true, base.supportThreshold(), base.coverageThreshold(),
                Integer.parseInt(System.getenv().getOrDefault("DIGEST_JUDGE_CHARS", String.valueOf(base.maxJudgeChars()))),
                false);

        StringBuilder report = new StringBuilder("# 摘要提示詞實驗\n\n");
        Map<String, double[]> totals = new LinkedHashMap<>();
        List<String> samples = new ArrayList<>();
        for (String name : System.getenv("DIGEST_EXPERIMENT").split(",")) {
            UUID id = jdbc.sql("""
                    SELECT t.document_id FROM document d JOIN parse_task t ON t.id = d.task_id
                    WHERE d.source_name = ? AND t.document_id IS NOT NULL LIMIT 1
                    """).param(name.strip()).query(UUID.class).single();
            String correlation = CorrelationIds.parsed(id);
            List<DigestChunk> stored = digests.chunks(id);
            UnifiedDoc doc = UnifiedDocJson.read(parsed.findById(id).orElseThrow().getContent());
            List<DigestChunk> full = FullTableContent.apply(stored, doc, settings.chunkerOptions());
            report.append("## ").append(name.strip()).append("\n\n| 變體 | 章節 | 依據 | 涵蓋 | 不合格 | 摘要 token |\n|---|---|---|---|---|---|\n");
            Map<String, List<DigestRow>> byVariant = new LinkedHashMap<>();
            for (Variant v : variants) {
                DocumentDigester d = new DocumentDigester(
                        CachedDigestCalls.llm((role, purpose, prompt) -> gateway.text(role, purpose, prompt,
                                correlation), cache, ai.llm().model()),
                        embedder::embedDocuments,
                        CachedDigestCalls.judge(new JevDigestJudge(jev, correlation), cache, ai.jev().model(),
                                JevDigestJudge.QUESTIONS_VERSION),
                        options, v.prompts());
                List<DigestRow> rows = d.digest(id, v.fullTables() ? full : stored);
                byVariant.put(v.name(), rows);
                List<DigestRow> sections = rows.subList(1, rows.size());
                double sup = sections.stream().mapToDouble(r -> r.support() == null ? 0 : r.support()).average().orElse(0);
                double cov = sections.stream().mapToDouble(r -> r.coverage() == null ? 0 : r.coverage()).average().orElse(0);
                long bad = sections.stream().filter(DigestRow::needsReview).count();
                double tok = sections.stream().mapToInt(DigestRow::tokenEstimate).average().orElse(0);
                report.append(String.format(Locale.ROOT, "| %s | %d | %.2f | %.2f | %d | %.0f |%n", v.name(),
                        sections.size(), sup, cov, bad, tok));
                double[] t = totals.computeIfAbsent(v.name(), k -> new double[4]);
                t[0] += sections.size();
                t[1] += sup * sections.size();
                t[2] += cov * sections.size();
                t[3] += bad;
            }
            report.append('\n');
            // 樣本：每份文件第一個表格章節，列出各變體的摘要
            int tableSection = firstTableSection(byVariant.values().iterator().next(), stored);
            if (tableSection > 0) {
                StringBuilder sb = new StringBuilder("### 樣本：" + name.strip() + " 章節 "
                        + byVariant.values().iterator().next().get(tableSection).headingPath() + "\n\n");
                byVariant.forEach((k, rows) -> sb.append("**").append(k).append("**（依據 ")
                        .append(fmt(rows.get(tableSection).support())).append("，涵蓋 ")
                        .append(fmt(rows.get(tableSection).coverage())).append("）\n\n")
                        .append(rows.get(tableSection).content()).append("\n\n"));
                samples.add(sb.toString());
            }
        }
        report.append("## 合計（章節加權）\n\n| 變體 | 章節 | 依據 | 涵蓋 | 不合格 |\n|---|---|---|---|---|\n");
        totals.forEach((k, t) -> report.append(String.format(Locale.ROOT, "| %s | %.0f | %.2f | %.2f | %.0f |%n", k,
                t[0], t[1] / t[0], t[2] / t[0], t[3])));
        report.append("\n");
        samples.forEach(report::append);
        Path out = Path.of("..", "logs", System.getenv().getOrDefault("DIGEST_REPORT", "digest-experiment.md"));
        Files.writeString(out, report.toString(), StandardCharsets.UTF_8);
        System.out.println("已輸出 " + out.toAbsolutePath().normalize());
    }

    /**
     * 圖片是否值得放進摘要（IMAGE_EXPERIMENT=1 時執行）：對所有圖片切塊，以 Jev 判斷文字內容（圖說、圖片類型、圖內 OCR 文字；
     * 圖片本身不出境）是否含可作為資料的關鍵數值或結論。結果寫到 logs/image-experiment.md。
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "IMAGE_EXPERIMENT", matches = ".+")
    void classifyImages() throws IOException {
        io.docrefinery.llm.jev.JevQuestion informative = new io.docrefinery.llm.jev.JevQuestion.Noul(
                "`figure` 是一張圖片的文字描述（圖說、圖片類型、圖內辨識出的文字）。這張圖是否含有能幫助理解文件內容的關鍵數據或結論"
                        + "（例如統計圖的數值、比例、排名、趨勢），值得寫進文件摘要？",
                "圖內有具體數值、比例或可讀出的結論（例如各組百分比、趨勢），讀者需要它才能完整理解內容",
                "只是示意圖、工程圖、流程圖、照片、圖示、條碼或 QR 碼，或只有元件編號、看不出數據");
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT d.source_name, c.id, c.content FROM document_chunk c
                JOIN parse_task t ON t.document_id = c.document_id JOIN document d ON d.task_id = t.id
                WHERE c.kind = 'IMAGE' ORDER BY d.source_name, c.ordinal
                """).query().listOfRows();
        // 共用解析結果的文件只算一次
        Map<Object, Map<String, Object>> unique = new LinkedHashMap<>();
        rows.forEach(r -> unique.putIfAbsent(r.get("id"), r));
        StringBuilder sb = new StringBuilder("# 圖片是否放進摘要（Jev，只看文字）\n\n| 文件 | 類型 | 機率 | 內容 |\n|---|---|---|---|\n");
        Map<String, double[]> byType = new LinkedHashMap<>();
        for (Map<String, Object> r : unique.values()) {
            String content = (String) r.get("content");
            double p = jev.ask("figure-informative", Map.of("figure", content), Map.of("informative", informative), null)
                    .get("informative") instanceof io.docrefinery.llm.jev.JevAnswer.Noul n ? n.probability() : 0;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("（([^）]*)）").matcher(content);
            String type = m.find() ? m.group(1) : "";
            double[] t = byType.computeIfAbsent(type, k -> new double[3]);
            t[0]++;
            t[1] += p;
            t[2] += p >= 0.5 ? 1 : 0;
            sb.append(String.format(Locale.ROOT, "| %s | %s | %.2f | %s |%n", r.get("source_name"), type, p,
                    content.replace("\n", " / ").replace("|", "／").substring(0, Math.min(160, content.length()))));
        }
        sb.append("\n## 依圖片類型\n\n| 類型 | 張數 | 平均機率 | ≥0.5 |\n|---|---|---|---|\n");
        byType.forEach((k, t) -> sb.append(String.format(Locale.ROOT, "| %s | %.0f | %.2f | %.0f |%n", k, t[0], t[1] / t[0], t[2])));
        Files.writeString(Path.of("..", "logs", "image-experiment.md"), sb.toString(), StandardCharsets.UTF_8);
        System.out.println("已輸出 image-experiment.md，共 " + unique.size() + " 張");
    }

    @Autowired
    io.docrefinery.core.storage.ObjectStore objects;

    /**
     * 直接看圖的比較實驗（VISUAL_EXPERIMENT=1 時執行；使用者 2026-11-08 授權本實驗暫不受「圖片不出境」限制，正式流程不送圖）：
     * 同一題「是否含關鍵數據」分三種輸入問 Jev 1.14——只有文字（現行）、只有圖片、圖片＋文字，結果寫到 logs/image-visual-experiment.md。
     * 圖片依 Jev 限制縮放到每邊 256～1568 px；直接呼叫 API（JevClient 尚不支援圖片），金鑰不寫入任何輸出。
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "VISUAL_EXPERIMENT", matches = ".+")
    void classifyImagesVisually() throws Exception {
        String question = "這張圖是否含有能幫助理解文件內容的關鍵數據或結論（例如統計圖的數值、比例、排名、趨勢），值得寫進文件摘要？";
        Map<String, String> criteria = Map.of(
                "true", "圖內有具體數值、比例或可讀出的結論（例如各組百分比、趨勢），讀者需要它才能完整理解內容",
                "false", "只是示意圖、工程圖、流程圖、照片、圖示、條碼或 QR 碼，或只有元件編號、看不出數據");
        org.springframework.web.client.RestClient http = org.springframework.web.client.RestClient.create();
        tools.jackson.databind.json.JsonMapper json = tools.jackson.databind.json.JsonMapper.builder().build();
        java.util.function.ToDoubleFunction<String> textOnly = CachedDigestCalls.figure(
                io.docrefinery.pipeline.digest.FigureFilter.jev(jev, null),
                CachedDigestCalls.of(cacheStore, Clock.systemUTC()), ai.jev().model());

        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT DISTINCT ON (c.id) d.source_name, c.id, c.content, c.block_ids::text AS block_ids, c.document_id
                FROM document_chunk c JOIN parse_task t ON t.document_id = c.document_id JOIN document d ON d.task_id = t.id
                WHERE c.kind = 'IMAGE' ORDER BY c.id
                """).query().listOfRows();
        Map<UUID, UnifiedDoc> docs = new LinkedHashMap<>();
        StringBuilder sb = new StringBuilder("# 直接看圖比較（Jev 1.14）\n\n"
                + "| 文件 | 類型 | 只有文字 | 只有圖片 | 圖片＋文字 | 尺寸 | 內容 |\n|---|---|---|---|---|---|---|\n");
        int skipped = 0;
        int compared = 0;
        int agree = 0;
        for (Map<String, Object> r : rows) {
            UUID parsedId = (UUID) r.get("document_id");
            UnifiedDoc doc = docs.computeIfAbsent(parsedId,
                    k -> UnifiedDocJson.read(parsed.findById(k).orElseThrow().getContent()));
            List<String> blockIds = json.readValue((String) r.get("block_ids"),
                    new tools.jackson.core.type.TypeReference<List<String>>() { });
            String ref = doc.pages().stream().flatMap(pg -> pg.blocks().stream())
                    .filter(b -> b instanceof io.docrefinery.core.doc.ImageBlock && blockIds.contains(b.id()))
                    .map(b -> ((io.docrefinery.core.doc.ImageBlock) b).sourceRef()).filter(java.util.Objects::nonNull)
                    .findFirst().orElse(null);
            byte[] png = ref == null ? null : objects.get(ref).map(DigestPromptLiveTest::fitForJev).orElse(null);
            String content = (String) r.get("content");
            if (png == null) {
                skipped++;
                continue;
            }
            String asset = UUID.randomUUID().toString();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", "jev-1.14.0");
            body.put("state", Map.of("image", asset, "figure", content));
            body.put("assets", Map.of(asset, Map.of("type", "image", "format", "png",
                    "data_base64", java.util.Base64.getEncoder().encodeToString(png))));
            body.put("questions", Map.of(
                    "image_only", Map.of("type", "noul", "instructions", "只看圖片 `image`（不要參考 `figure`）。" + question,
                            "criteria", criteria),
                    "image_text", Map.of("type", "noul", "instructions",
                            "看圖片 `image`，並參考它的文字描述 `figure`（圖說、圖片類型、圖內辨識文字）。" + question,
                            "criteria", criteria)));
            java.awt.image.BufferedImage dim = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
            String resp;
            try {
                resp = http.post().uri(ai.jev().baseUrl() + "/v1/systemone")
                    .header("Authorization", "Bearer " + ai.jev().apiKey())
                    .header("TypeSafe-Danger-Zone-Images", "true")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .body(json.writeValueAsString(body)).retrieve().body(String.class);
            } catch (org.springframework.web.client.HttpClientErrorException e) {
                skipped++;
                sb.append(String.format(Locale.ROOT, "| %s | 錯誤 %d | | | | %dx%d | %s |%n", r.get("source_name"),
                        e.getStatusCode().value(), dim.getWidth(), dim.getHeight(), e.getResponseBodyAsString()
                                .replace("|", "／")));
                continue;
            }
            tools.jackson.databind.JsonNode answers = json.readTree(resp).path("answers");
            double img = answers.path("image_only").path("noul").asDouble(-1);
            double both = answers.path("image_text").path("noul").asDouble(-1);
            double text = textOnly.applyAsDouble(content);
            compared++;
            agree += (text >= 0.5) == (both >= 0.5) ? 1 : 0;
            java.awt.image.BufferedImage bi = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("（([^）]*)）").matcher(content);
            sb.append(String.format(Locale.ROOT, "| %s | %s | %.2f | %.2f | %.2f | %dx%d | %s |%n", r.get("source_name"),
                    m.find() ? m.group(1) : "", text, img, both, bi.getWidth(), bi.getHeight(),
                    content.replace("\n", " / ").replace("|", "／").substring(0, Math.min(120, content.length()))));
        }
        sb.append(String.format(Locale.ROOT, "%n比較 %d 張（略過 %d 張：找不到圖檔或尺寸不合）；只看文字與圖片＋文字判斷一致 %d 張。%n",
                compared, skipped, agree));
        Files.writeString(Path.of("..", "logs", "image-visual-experiment.md"), sb.toString(), StandardCharsets.UTF_8);
        System.out.println("已輸出 image-visual-experiment.md");
    }

    /** 正式路徑驗證：JevClient.askWithImages 經 FigureFilter.jevVisual 判斷「只有圖名」的統計圖（VISUAL_EXPERIMENT 時執行）。 */
    @Test
    @EnabledIfEnvironmentVariable(named = "VISUAL_EXPERIMENT", matches = ".+")
    void visualFallbackThroughJevClient() {
        Map<String, Object> r = jdbc.sql("""
                SELECT c.id, c.document_id, c.content, c.block_ids::text AS block_ids FROM document_chunk c
                WHERE c.kind = 'IMAGE' AND c.content LIKE '%失業者曾遇就業機會%' AND c.content NOT LIKE '%圓餅圖%' LIMIT 1
                """).query().singleRow();
        UnifiedDoc doc = UnifiedDocJson.read(parsed.findById((UUID) r.get("document_id")).orElseThrow().getContent());
        Map<String, String> refs = new LinkedHashMap<>();
        doc.pages().forEach(pg -> pg.blocks().forEach(b -> {
            if (b instanceof io.docrefinery.core.doc.ImageBlock img && img.sourceRef() != null) {
                refs.put(img.id(), img.sourceRef());
            }
        }));
        List<String> blocks = tools.jackson.databind.json.JsonMapper.builder().build().readValue(
                (String) r.get("block_ids"), new tools.jackson.core.type.TypeReference<List<String>>() { });
        DigestChunk chunk = new DigestChunk((UUID) r.get("id"), 0, "IMAGE", (String) r.get("content"), List.of(), 1, 1,
                blocks);
        Double p = io.docrefinery.pipeline.digest.FigureFilter.jevVisual(jev, "experiment",
                c -> c.blockIds().stream().map(refs::get).filter(java.util.Objects::nonNull).findFirst()
                        .flatMap(objects::get), null, ai.jev().model()).apply(chunk);
        System.out.println("看圖判斷：" + p);
        org.assertj.core.api.Assertions.assertThat(p).isGreaterThan(0.5);
    }

    /** 縮放到 Jev 的限制（每邊 256～1568 px、總像素 ≥ 78,400），輸出 PNG；比例太極端無法同時滿足時回傳 null。 */
    static byte[] fitForJev(byte[] raw) {
        try {
            java.awt.image.BufferedImage src = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(raw));
            if (src == null) {
                return null;
            }
            double w = src.getWidth();
            double h = src.getHeight();
            double scale = Math.min(1.0, Math.min(1024 / w, 1024 / h));
            if (Math.min(w, h) * scale < 320) {
                scale = 320 / Math.min(w, h);
            }
            int nw = (int) Math.round(w * scale);
            int nh = (int) Math.round(h * scale);
            if (nw > 1024 || nh > 1024 || nw < 256 || nh < 256 || (long) nw * nh < 78_400) {
                return null;
            }
            java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(nw, nh,
                    java.awt.image.BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g = out.createGraphics();
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, nw, nh);
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                    java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(src, 0, 0, nw, nh, null);
            g.dispose();
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(out, "png", bos);
            return bos.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }

    /** 第一個以表格為主的章節（rows 的索引，0 為文件摘要）。 */
    private static int firstTableSection(List<DigestRow> rows, List<DigestChunk> chunks) {
        Map<UUID, String> kind = new LinkedHashMap<>();
        chunks.forEach(c -> kind.put(c.id(), c.kind()));
        for (int i = 1; i < rows.size(); i++) {
            if (rows.get(i).chunkIds().stream().anyMatch(c -> "TABLE".equals(kind.get(c)))) {
                return i;
            }
        }
        return -1;
    }

    private static String fmt(Double d) {
        return d == null ? "—" : String.format(Locale.ROOT, "%.2f", d);
    }
}
