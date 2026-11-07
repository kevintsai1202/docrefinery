package io.docrefinery.llm;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.llm.audit.AiCallRecord;
import io.docrefinery.llm.audit.AuditSettings;
import io.docrefinery.llm.audit.Maskers;
import io.docrefinery.llm.chat.AuditingChatModel;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.LlmSettings;
import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.llm.embedding.VoyageEmbedder;
import io.docrefinery.llm.embedding.VoyageSettings;
import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import io.docrefinery.llm.jev.JevSettings;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.web.client.RestClient;

/**
 * 對真實供應商的驗證（會產生費用）。各自以環境變數閘控，未設定時略過。
 * 執行方式（PowerShell 7，專案根目錄）：先把 .env 載入環境變數再跑，見 llm/CLAUDE.md。
 */
class ProvidersLiveTest {

    /** 摘要的結構化輸出。 */
    record Summary(String summary, List<String> numbers) {
    }

    private final List<AiCallRecord> records = Collections.synchronizedList(new ArrayList<>());
    private final AuditSettings audit = new AuditSettings("live-test", false);

    @Test
    @EnabledIfEnvironmentVariable(named = "API_KEY", matches = ".+")
    void museSparkStructuredSummary() {
        String model = System.getenv().getOrDefault("LLM_MODEL", "muse-spark-1.3-contributor");
        OpenAiChatModel raw = OpenAiChatModel.builder().options(OpenAiChatOptions.builder()
                .apiKey(System.getenv("API_KEY"))
                .baseUrl(System.getenv().getOrDefault("LLM_BASE_URL", "https://api.meta.ai/v1"))
                .model(model).maxRetries(0).build()).build();
        LlmGateway gateway = new LlmGateway(new AuditingChatModel(raw, records::add, Maskers.taiwanNationalId(), audit,
                "meta", model), new LlmSettings(model, Map.of(ModelRole.SUMMARY, "minimal"), Duration.ofMinutes(2)), io.docrefinery.llm.audit.RetryPolicy.noRetry(), null);

        Summary s = gateway.structured(ModelRole.SUMMARY, "live-summary",
                "用一句繁體中文摘要，並列出原文中的數字：新北市 113 年長照據點 412 處，較前一年增加 37 處。",
                Summary.class, null);

        assertThat(s.summary()).isNotBlank();
        assertThat(String.join(",", s.numbers())).contains("412");
        assertThat(records.getFirst().status()).isEqualTo(AiCallRecord.Status.SUCCESS);
        assertThat(records.getFirst().completionTokens()).isPositive();
    }

    /** 巢狀結構（清單內含物件）在 strict json_schema 下可用（AI 建議議題用這個形狀）。 */
    record Topics(List<io.docrefinery.core.profile.TopicDefinition> topics) {
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "API_KEY", matches = ".+")
    void museSparkNestedStructuredOutput() {
        String model = System.getenv().getOrDefault("LLM_MODEL", "muse-spark-1.3-contributor");
        OpenAiChatModel raw = OpenAiChatModel.builder().options(OpenAiChatOptions.builder()
                .apiKey(System.getenv("API_KEY"))
                .baseUrl(System.getenv().getOrDefault("LLM_BASE_URL", "https://api.meta.ai/v1"))
                .model(model).maxRetries(0).build()).build();
        LlmGateway gateway = new LlmGateway(new AuditingChatModel(raw, records::add, Maskers.taiwanNationalId(), audit,
                "meta", model), new LlmSettings(model, Map.of(ModelRole.SYNTHESIS, "medium"), Duration.ofMinutes(2)),
                io.docrefinery.llm.audit.RetryPolicy.noRetry(), null);

        Topics t = gateway.structured(ModelRole.SYNTHESIS, "live-suggest",
                "為「政府統計報告」領域提出 5 個議題分類，每個含 name（10 字內）與 description（一句判斷依據），繁體中文。",
                Topics.class, null);

        assertThat(t.topics()).hasSizeGreaterThanOrEqualTo(3)
                .allSatisfy(x -> assertThat(x.name()).isNotBlank());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "TYPESAFE_API_KEY", matches = ".+")
    void jevClassifyAndRerank() {
        JevClient jev = new JevClient(RestClient.create(), new JevSettings("https://api.typesafe.ai",
                System.getenv("TYPESAFE_API_KEY"), "jev-1.14.0", 4), records::add, Maskers.taiwanNationalId(), audit, io.docrefinery.llm.audit.RetryPolicy.noRetry());
        Map<String, String> topics = new LinkedHashMap<>();
        topics.put("長期照顧", "長照服務、據點、照顧人力");
        topics.put("交通", "道路、捷運、公車");
        topics.put("其他", "以上皆非");

        Map<String, JevAnswer> a = jev.ask("live-classify", Map.of("chunk", "新北市長照據點 412 處，較前一年增加 37 處。"),
                Map.of("topic", new JevQuestion.Choice("`chunk` 的主要議題是哪一個？", topics)), null);
        List<Double> scores = jev.relevance("長照據點數量", List.of("新北市長照據點 412 處。", "捷運環狀線通車。"), null);

        assertThat(((JevAnswer.Choice) a.get("topic")).choice()).isEqualTo("長期照顧");
        assertThat(scores.get(0)).isGreaterThan(scores.get(1));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "VOYAGE_API_KEY", matches = ".+")
    void voyageEmbeds() {
        VoyageEmbedder voyage = new VoyageEmbedder(RestClient.create(), new VoyageSettings("https://api.voyageai.com",
                System.getenv("VOYAGE_API_KEY"), System.getenv().getOrDefault("EMBEDDING_MODEL", "voyage-4"), 1024, 64), records::add, Maskers.taiwanNationalId(), audit, io.docrefinery.llm.audit.RetryPolicy.noRetry());

        List<float[]> docs = voyage.embedDocuments(List.of("新北市長照據點 412 處", "捷運環狀線通車"));
        float[] q = voyage.embedQuery("長照據點數量");

        assertThat(docs).hasSize(2).allSatisfy(v -> assertThat(v).hasSize(1024));
        assertThat(cosine(q, docs.get(0))).isGreaterThan(cosine(q, docs.get(1)));
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return dot / Math.sqrt(na * nb);
    }
}
