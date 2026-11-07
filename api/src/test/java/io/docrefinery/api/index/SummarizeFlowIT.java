package io.docrefinery.api.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.docrefinery.api.task.ParseWorker;
import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.embedding.TextEmbedder;
import io.docrefinery.core.parse.ParseOptions;
import io.docrefinery.core.parse.ParseSource;
import io.docrefinery.core.parse.ParserAdapter;
import io.docrefinery.llm.audit.AuditSettings;
import io.docrefinery.llm.audit.Maskers;
import io.docrefinery.llm.audit.RetryPolicy;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.LlmSettings;
import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import io.docrefinery.llm.jev.JevSettings;
import io.docrefinery.pipeline.summary.TopicSummarizer;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 報告×議題摘要全流程：解析 → 建索引 → 歸類 → 摘要（待審切塊不納入）→ 人工改判後只重做受影響的議題 →
 * 議題變更刪除摘要。解析器、向量模型、Jev、LLM 都用假實作；PostgreSQL 與 RustFS 用 Testcontainers。
 */
@SpringBootTest(properties = {
        "docrefinery.worker.enabled=false",
        // 假金鑰只為了建立相關 Bean；向量模型、Jev、LLM 由下方 @Primary 假實作取代
        "docrefinery.ai.voyage.api-key=it-fake",
        "docrefinery.ai.jev.api-key=it-fake",
        "docrefinery.ai.llm.api-key=it-fake"
})
@AutoConfigureMockMvc
@Testcontainers
class SummarizeFlowIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.7-pg18").asCompatibleSubstituteFor("postgres"));

    @Container
    static final GenericContainer<?> RUSTFS = new GenericContainer<>("rustfs/rustfs:1.0.4")
            .withExposedPorts(9000)
            .withEnv("RUSTFS_ACCESS_KEY", "it-access")
            .withEnv("RUSTFS_SECRET_KEY", "it-secret-key")
            .waitingFor(Wait.forHttp("/health").forPort(9000).forStatusCode(200));

    @DynamicPropertySource
    static void s3(DynamicPropertyRegistry r) {
        r.add("docrefinery.s3.endpoint", () -> "http://" + RUSTFS.getHost() + ":" + RUSTFS.getMappedPort(9000));
        r.add("docrefinery.s3.access-key", () -> "it-access");
        r.add("docrefinery.s3.secret-key", () -> "it-secret-key");
        r.add("docrefinery.s3.bucket", () -> "docrefinery-it");
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 假 LLM 收到的摘要提示詞（記錄呼叫次數與內容）。 */
    static final List<String> PROMPTS = new CopyOnWriteArrayList<>();

    @Autowired
    MockMvc mvc;
    @Autowired
    ParseWorker parseWorker;
    @Autowired
    IndexWorker indexWorker;
    @Autowired
    ClassifyWorker classifyWorker;
    @Autowired
    SummarizeWorker summarizeWorker;

    @Test
    void classifiedDocumentIsSummarizedPerTopic() throws Exception {
        String projectId = json(mvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"摘要測試\",\"domain\":\"gov-statistics\"}")).andExpect(status().isCreated()))
                .path("id").asString();
        mvc.perform(put("/api/v1/projects/{id}/topics", projectId).contentType(MediaType.APPLICATION_JSON)
                .content("[{\"name\":\"交通\",\"source\":\"AI\"},{\"name\":\"長期照顧\",\"source\":\"USER\"}]"))
                .andExpect(status().isOk());
        String docId = json(mvc.perform(multipart("/api/v1/documents")
                .file(new MockMultipartFile("file", "r.pdf", "application/pdf", pdf()))
                .param("projectId", projectId)).andExpect(status().isAccepted())).path("documentId").asString();

        // 歸類完成前不會摘要
        assertThat(summarizeWorker.runOnce()).isFalse();
        parseWorker.runOnce();
        indexWorker.runOnce();
        classifyWorker.runOnce();
        assertThat(summarizeWorker.runOnce()).isTrue();
        assertThat(summarizeWorker.runOnce()).isFalse();

        // 交通有摘要；長期照顧的唯一切塊信心低（待審），不納入 → 沒有摘要；「其他」不摘要
        JsonNode sums = json(mvc.perform(get("/api/v1/documents/{id}/summaries", docId)).andExpect(status().isOk()));
        assertThat(sums.path("status").asString()).isEqualTo("SUMMARIZED");
        assertThat(sums.path("summaries").findValuesAsString("topic")).containsExactly("交通");
        JsonNode point = sums.path("summaries").get(0).path("points").get(0);
        assertThat(point.path("text").asString()).isEqualTo("交通重點");
        assertThat(point.path("sources").get(0).path("pageFrom").asInt()).isEqualTo(1);
        assertThat(point.path("support").asDouble()).isEqualTo(0.9);
        assertThat(PROMPTS).hasSize(1);

        // 人工確認長照切塊 → 只重做長期照顧（交通輸入沒變，不重送 LLM）
        JsonNode review = json(mvc.perform(get("/api/v1/projects/{id}/review", projectId)));
        String longCare = java.util.stream.StreamSupport.stream(review.spliterator(), false)
                .filter(r -> r.path("topic").asString().equals("長期照顧")).findFirst().orElseThrow()
                .path("chunkId").asString();
        mvc.perform(put("/api/v1/documents/{id}/topics/{chunk}", docId, longCare).contentType(MediaType.APPLICATION_JSON)
                .content("{\"topic\":\"長期照顧\",\"reviewer\":\"王小明\"}")).andExpect(status().isOk());
        assertThat(summarizeWorker.runOnce()).isTrue();
        assertThat(PROMPTS).hasSize(2);
        assertThat(PROMPTS.get(1)).contains("長期照顧").doesNotContain("捷運");
        JsonNode after = json(mvc.perform(get("/api/v1/documents/{id}/summaries", docId)));
        assertThat(after.path("summaries").findValuesAsString("topic")).containsExactly("交通", "長期照顧");

        // 跨文件：專案內同議題的摘要
        JsonNode byTopic = json(mvc.perform(get("/api/v1/projects/{id}/summaries", projectId).param("topic", "交通"))
                .andExpect(status().isOk()));
        assertThat(byTopic).singleElement().satisfies(s -> assertThat(s.path("documentId").asString()).isEqualTo(docId));

        // 議題變更 → 摘要刪除、重新排入
        mvc.perform(put("/api/v1/projects/{id}/topics", projectId).contentType(MediaType.APPLICATION_JSON)
                .content("[{\"name\":\"交通\",\"source\":\"AI\"}]")).andExpect(status().isOk());
        JsonNode reset = json(mvc.perform(get("/api/v1/documents/{id}/summaries", docId)));
        assertThat(reset.path("summaries")).isEmpty();
        assertThat(reset.path("status").asString()).isEqualTo("PENDING");
    }

    private static JsonNode json(ResultActions r) throws Exception {
        return JSON.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static byte[] pdf() throws IOException {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < 3; i++) {
                d.addPage(new PDPage());
            }
            d.save(out);
            return out.toByteArray();
        }
    }

    @TestConfiguration
    static class Fakes {
        @Bean
        @Primary
        ParserAdapter fakeParser() {
            return new ParserAdapter() {
                @Override
                public String engineName() {
                    return "docling-serve";
                }

                @Override
                public UnifiedDoc parse(ParseSource source, ParseOptions options) {
                    List<Page> pages = List.of(page(1, "捷運環狀線通車。"), page(2, "天氣晴。"), page(3, "長照據點增加。"));
                    return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, source.fileName(), source.sha256(),
                            new EngineInfo("docling-serve", "fake"), Instant.now(), pages);
                }
            };
        }

        @Bean
        @Primary
        TextEmbedder fakeEmbedder() {
            return new TextEmbedder() {
                @Override
                public String modelId() {
                    return "fake:const";
                }

                @Override
                public int dimensions() {
                    return DocumentChunkStore.DIMENSIONS;
                }

                @Override
                public List<float[]> embedDocuments(List<String> texts) {
                    return texts.stream().map(t -> vec()).toList();
                }

                @Override
                public float[] embedQuery(String query) {
                    return vec();
                }
            };
        }

        /** 歸類：捷運→交通（高信心）、天氣→其他、長照→長期照顧（低信心待審）；支持檢查一律 0.9。 */
        @Bean
        @Primary
        JevClient fakeJev() {
            return new JevClient(RestClient.create(), new JevSettings("http://unused", "k", "jev-test", 4), r -> { },
                    Maskers.none(), new AuditSettings("default", false), RetryPolicy.noRetry()) {
                @Override
                public Map<String, JevAnswer> ask(String purpose, Map<String, ?> state,
                        Map<String, JevQuestion> questions, String correlationId) {
                    if (questions.containsKey("supported")) {
                        return Map.of("supported", new JevAnswer.Noul(0.9));
                    }
                    String content = (String) state.get("content");
                    String topic = content.startsWith("捷運") ? "交通" : content.startsWith("天氣") ? "其他" : "長期照顧";
                    double confidence = content.startsWith("長照") ? 0.4 : 0.95;
                    return Map.of("topic", new JevAnswer.Choice(topic, confidence, Map.of(topic, confidence)));
                }

                @Override
                public List<Double> relevance(String query, List<String> candidates, String correlationId) {
                    return candidates.stream().map(c -> 0.5).toList();
                }
            };
        }

        /** 假 LLM：記錄提示詞，回一個引用 C1 的重點（議題名＋「重點」）。 */
        @Bean
        @Primary
        LlmGateway fakeGateway() {
            return new LlmGateway(null, new LlmSettings("fake-llm", Map.of(), Duration.ofSeconds(1)),
                    RetryPolicy.noRetry(), null) {
                @Override
                @SuppressWarnings("unchecked")
                public <T> T structured(ModelRole role, String purpose, String prompt, Class<T> type,
                        String correlationId) {
                    PROMPTS.add(prompt);
                    String topic = prompt.contains("「交通」") ? "交通" : "長期照顧";
                    return (T) new TopicSummarizer.Points(List.of(new TopicSummarizer.RawPoint(topic + "重點", List.of("1"))));
                }
            };
        }

        private static Page page(int no, String text) {
            return new Page(no, 595.0, 842.0,
                    List.of(new TextBlock("#/texts/0", no, null, false, TextRole.PARAGRAPH, text, null)));
        }

        private static float[] vec() {
            float[] v = new float[DocumentChunkStore.DIMENSIONS];
            v[0] = 1;
            return v;
        }
    }
}
