package io.docrefinery.pipeline.summary;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.llm.audit.AuditSettings;
import io.docrefinery.llm.audit.Maskers;
import io.docrefinery.llm.audit.RetryPolicy;
import io.docrefinery.llm.chat.AuditingChatModel;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.LlmSettings;
import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevSettings;
import io.docrefinery.pipeline.chunk.ChunkerOptions;
import io.docrefinery.pipeline.chunk.StructuralChunker;
import io.docrefinery.storage.summary.SummaryInput;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.web.client.RestClient;

/**
 * 真實 Muse＋Jev 摘要樣本 p16-17 的「就業與勞動」議題（會產生費用，需 API_KEY 與 TYPESAFE_API_KEY）。
 * 印出重點、來源頁碼與支持機率，供人工檢查摘要品質。
 */
class TopicSummarizerLiveTest {

    @Test
    @EnabledIfEnvironmentVariable(named = "API_KEY", matches = ".+")
    @EnabledIfEnvironmentVariable(named = "TYPESAFE_API_KEY", matches = ".+")
    void summarizesRealChunks() throws IOException {
        UnifiedDoc doc;
        try (InputStream in = getClass().getResourceAsStream("/fixtures/p16-17-unifieddoc.json")) {
            doc = UnifiedDocJson.read(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        List<SummaryInput> chunks = new StructuralChunker(ChunkerOptions.defaults()).chunk(doc).chunks().stream()
                .map(c -> new SummaryInput("就業與勞動", UUID.randomUUID(), c.ordinal(), c.pageFrom(), c.headingPath(),
                        c.content(), false))
                .toList();
        String model = System.getenv().getOrDefault("LLM_MODEL", "muse-spark-1.3-contributor");
        OpenAiChatModel raw = OpenAiChatModel.builder().options(OpenAiChatOptions.builder()
                .apiKey(System.getenv("API_KEY"))
                .baseUrl(System.getenv().getOrDefault("LLM_BASE_URL", "https://api.meta.ai/v1"))
                .model(model).maxRetries(0).build()).build();
        AuditSettings audit = new AuditSettings("live-test", false);
        LlmGateway gateway = new LlmGateway(new AuditingChatModel(raw, r -> { }, Maskers.taiwanNationalId(), audit,
                "meta", model), new LlmSettings(model, Map.of(ModelRole.SUMMARY, "minimal", ModelRole.SYNTHESIS, "medium"),
                Duration.ofMinutes(3)), RetryPolicy.of(3, Duration.ofSeconds(1)), null);
        JevClient jev = new JevClient(RestClient.create(), new JevSettings("https://api.typesafe.ai",
                System.getenv("TYPESAFE_API_KEY"), "jev-1.14.0", 4), r -> { }, Maskers.taiwanNationalId(), audit,
                RetryPolicy.of(3, Duration.ofSeconds(1)));

        TopicSummaryResult r = new TopicSummarizer(gateway, jev, new SummaryOptions(6000, 8, 3000, 0.5))
                .summarize(UUID.randomUUID(), "就業與勞動", chunks);

        for (SummaryPoint p : r.points()) {
            System.out.printf("・%s（來源頁 %s，支持 %.2f%s）%n", p.text(),
                    p.sources().stream().map(s -> String.valueOf(s.pageFrom())).distinct().toList(), p.support(),
                    p.needsReview() ? "，待審" : "");
        }
        assertThat(r.points()).isNotEmpty().allSatisfy(p -> assertThat(p.sources()).isNotEmpty());
    }
}
