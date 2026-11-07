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
import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import io.docrefinery.llm.jev.JevSettings;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
 * 議題歸類全流程：建專案與議題 → 上傳到專案 → 解析 → 建索引 → Jev 歸類 → 查文件議題與待審清單 → 改議題後重新排入。
 * 解析器、向量模型、Jev 都用假實作（不連外）；PostgreSQL（pgvector）與 RustFS 用 Testcontainers。
 */
@SpringBootTest(properties = {
        "docrefinery.worker.enabled=false",
        // 假金鑰只為了建立相關 Bean；向量模型與 Jev 由下方 @Primary 假實作取代
        "docrefinery.ai.voyage.api-key=it-fake",
        "docrefinery.ai.jev.api-key=it-fake",
        "docrefinery.ai.llm.api-key=",
        // 至少 5 筆才算足夠：讓專案範圍（3 個切塊）不足時擴大到全庫
        "docrefinery.search.min-hits=5"
})
@AutoConfigureMockMvc
@Testcontainers
class ClassifyFlowIT {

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

    @Autowired
    MockMvc mvc;
    @Autowired
    ParseWorker parseWorker;
    @Autowired
    IndexWorker indexWorker;
    @Autowired
    ClassifyWorker classifyWorker;

    @Test
    void uploadedDocumentIsClassifiedIntoProjectTopics() throws Exception {
        String projectId = json(mvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"歸類測試\",\"domain\":\"gov-statistics\"}")).andExpect(status().isCreated()))
                .path("id").asString();
        mvc.perform(put("/api/v1/projects/{id}/topics", projectId).contentType(MediaType.APPLICATION_JSON)
                .content("[{\"name\":\"交通\",\"description\":\"道路、捷運\",\"source\":\"AI\"},"
                        + "{\"name\":\"長期照顧\",\"source\":\"USER\"}]")).andExpect(status().isOk());
        String docId = json(mvc.perform(multipart("/api/v1/documents")
                .file(new MockMultipartFile("file", "r.pdf", "application/pdf", pdf(3)))
                .param("projectId", projectId)).andExpect(status().isAccepted())).path("documentId").asString();

        // 解析與建索引之前不會歸類
        assertThat(classifyWorker.runOnce()).isFalse();
        assertThat(parseWorker.runOnce()).isTrue();
        assertThat(indexWorker.runOnce()).isTrue();
        assertThat(classifyWorker.runOnce()).isTrue();
        assertThat(classifyWorker.runOnce()).isFalse();

        JsonNode topics = json(mvc.perform(get("/api/v1/documents/{id}/topics", docId)).andExpect(status().isOk()));
        assertThat(topics.path("status").asString()).isEqualTo("CLASSIFIED");
        assertThat(topics.path("counts").path("交通").asInt()).isEqualTo(1);
        assertThat(topics.path("counts").path("其他").asInt()).isEqualTo(1);
        assertThat(topics.path("chunks")).hasSize(3);
        assertThat(topics.path("chunks").get(0).path("topic").asString()).isEqualTo("交通");
        assertThat(topics.path("chunks").get(0).path("pageFrom").asInt()).isEqualTo(1);

        // 待審：歸「其他」與信心低（0.4）的兩塊
        JsonNode review = json(mvc.perform(get("/api/v1/projects/{id}/review", projectId)).andExpect(status().isOk()));
        assertThat(review.findValuesAsString("topic")).containsExactly("其他", "長期照顧");
        assertThat(review.get(0).path("documentId").asString()).isEqualTo(docId);

        // 設定頁調低此專案的待審門檻（0.3）→ 信心 0.4 的長照切塊立即離開待審，不必重新歸類
        mvc.perform(put("/api/v1/settings/{key}", "classify.review-threshold").contentType(MediaType.APPLICATION_JSON)
                .content("{\"value\":\"0.3\",\"projectId\":\"" + projectId + "\",\"actor\":\"王小明\"}"))
                .andExpect(status().isOk());
        assertThat(json(mvc.perform(get("/api/v1/projects/{id}/review", projectId))).findValuesAsString("topic"))
                .containsExactly("其他");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/v1/settings/{key}", "classify.review-threshold").param("projectId", projectId))
                .andExpect(status().isOk());

        // 多層檢索：專案＋議題 → 專案 → 全庫（另一專案的文件，標示來自其他專案）
        String otherProject = json(mvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"另一專案\",\"domain\":\"gov-statistics\"}")).andExpect(status().isCreated()))
                .path("id").asString();
        mvc.perform(multipart("/api/v1/documents").file(new MockMultipartFile("file", "o.pdf", "application/pdf", pdf(4)))
                .param("projectId", otherProject)).andExpect(status().isAccepted());
        assertThat(parseWorker.runOnce()).isTrue();
        assertThat(indexWorker.runOnce()).isTrue();
        JsonNode hits = json(mvc.perform(get("/api/v1/search").param("q", "捷運").param("projectId", projectId)
                .param("topics", "交通")).andExpect(status().isOk()));
        assertThat(hits.get(0).path("tier").asString()).isEqualTo("PROJECT_TOPICS");
        assertThat(hits.get(0).path("content").asString()).startsWith("捷運");
        assertThat(hits.get(0).path("documentId").asString()).isEqualTo(docId);
        assertThat(hits.get(0).path("relevance").asDouble()).isEqualTo(0.5);
        assertThat(hits.findValuesAsString("tier")).contains("PROJECT", "TENANT");
        JsonNode tenantHit = java.util.stream.StreamSupport.stream(hits.spliterator(), false)
                .filter(h -> h.path("tier").asString().equals("TENANT")).findFirst().orElseThrow();
        assertThat(tenantHit.path("projectId").asString()).isEqualTo(otherProject);
        assertThat(tenantHit.path("otherProject").asBoolean()).isTrue();
        // 議題須搭配專案；專案不存在 404
        mvc.perform(get("/api/v1/search").param("q", "x").param("topics", "交通")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/search").param("q", "x").param("projectId", java.util.UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());

        // 人工改判：把歸「其他」的切塊改成「交通」→ 不再待審，保留 AI 原判與覆核者
        String otherChunk = review.get(0).path("chunkId").asString();
        JsonNode reviewed = json(mvc.perform(put("/api/v1/documents/{id}/topics/{chunk}", docId, otherChunk)
                .contentType(MediaType.APPLICATION_JSON).content("{\"topic\":\"交通\",\"reviewer\":\"王小明\"}"))
                .andExpect(status().isOk()));
        assertThat(reviewed.path("topic").asString()).isEqualTo("交通");
        assertThat(reviewed.path("aiTopic").asString()).isEqualTo("其他");
        assertThat(reviewed.path("reviewedBy").asString()).isEqualTo("王小明");
        assertThat(json(mvc.perform(get("/api/v1/projects/{id}/review", projectId))).findValuesAsString("topic"))
                .containsExactly("長期照顧");
        // 不在專案議題內 → 400；切塊不屬於該文件 → 404
        mvc.perform(put("/api/v1/documents/{id}/topics/{chunk}", docId, otherChunk)
                .contentType(MediaType.APPLICATION_JSON).content("{\"topic\":\"教育\",\"reviewer\":\"王小明\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/v1/documents/{id}/topics/{chunk}", docId, java.util.UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON).content("{\"topic\":\"交通\",\"reviewer\":\"王小明\"}"))
                .andExpect(status().isNotFound());

        // 議題改變 → 舊結果（含人工改判）清除、重新排入歸類
        mvc.perform(put("/api/v1/projects/{id}/topics", projectId).contentType(MediaType.APPLICATION_JSON)
                .content("[{\"name\":\"交通\",\"source\":\"AI\"}]")).andExpect(status().isOk());
        JsonNode reset = json(mvc.perform(get("/api/v1/documents/{id}/topics", docId)).andExpect(status().isOk()));
        assertThat(reset.path("status").asString()).isEqualTo("PENDING");
        assertThat(reset.path("chunks")).isEmpty();
        assertThat(classifyWorker.runOnce()).isTrue();
    }

    private static JsonNode json(ResultActions r) throws Exception {
        return JSON.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    /** 產生指定頁數的 PDF（頁數不同，內容雜湊就不同）。 */
    private static byte[] pdf(int pages) throws IOException {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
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
                    List<Page> pages = List.of(page(1, "捷運環狀線通車。"), page(2, "天氣晴。"), page(3, "長照據點與交通接送。"));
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

        /** 依內容回固定答案的假 Jev：捷運→交通（高信心）、天氣→其他、長照→長期照顧（低信心 0.4）。 */
        @Bean
        @Primary
        JevClient fakeJev() {
            return new JevClient(RestClient.create(), new JevSettings("http://unused", "k", "jev-test", 4), r -> { },
                    Maskers.none(), new AuditSettings("default", false), RetryPolicy.noRetry()) {
                @Override
                public Map<String, JevAnswer> ask(String purpose, Map<String, ?> state,
                        Map<String, JevQuestion> questions, String correlationId) {
                    String content = (String) state.get("content");
                    String topic = content.startsWith("捷運") ? "交通" : content.startsWith("天氣") ? "其他" : "長期照顧";
                    double confidence = content.startsWith("長照") ? 0.4 : 0.95;
                    return Map.of("topic", new JevAnswer.Choice(topic, confidence, Map.of(topic, confidence)));
                }

                /** 重排：一律回 0.5（不連外）。 */
                @Override
                public List<Double> relevance(String query, List<String> candidates, String correlationId) {
                    return candidates.stream().map(c -> 0.5).toList();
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
