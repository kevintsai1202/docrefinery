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
