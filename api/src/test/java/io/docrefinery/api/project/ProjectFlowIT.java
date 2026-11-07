package io.docrefinery.api.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.docrefinery.core.profile.DomainProfile;
import io.docrefinery.core.profile.TopicDefinition;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 專案（知識庫）流程：選領域建立專案 → 取 AI 建議議題 → 勾選並補充後儲存 → 上傳文件到該專案。
 * AI 建議以假實作取代（不呼叫 LLM）；PostgreSQL、RustFS 用 Testcontainers。
 */
@SpringBootTest(properties = {
        "docrefinery.worker.enabled=false",
        "docrefinery.ai.llm.api-key=",
        "docrefinery.ai.jev.api-key=",
        "docrefinery.ai.voyage.api-key="
})
@AutoConfigureMockMvc
@Testcontainers
class ProjectFlowIT {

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

    @Test
    void createProjectSuggestSaveTopicsAndUpload() throws Exception {
        // 領域清單來自專案根目錄 profiles/
        JsonNode domains = json(mvc.perform(get("/api/v1/domains")).andExpect(status().isOk()));
        assertThat(domains.findValuesAsString("id")).contains("gov-statistics");

        JsonNode project = json(mvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"北北基桃比較\",\"domain\":\"gov-statistics\"}")).andExpect(status().isCreated()));
        String id = project.path("id").asString();
        assertThat(project.path("domain").asString()).isEqualTo("gov-statistics");
        assertThat(project.path("topics")).isEmpty();

        JsonNode suggestions = json(mvc.perform(post("/api/v1/projects/{id}/topic-suggestions", id))
                .andExpect(status().isOk()));
        assertThat(suggestions.path("topics").findValuesAsString("name")).containsExactly("交通", "長期照顧");

        // 勾選 AI 建議中的「交通」，再補一個沒列出的
        JsonNode saved = json(mvc.perform(put("/api/v1/projects/{id}/topics", id).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        [{"name":"交通","description":"道路、捷運","source":"AI"},
                         {"name":"社會住宅","description":"","source":"USER"}]
                        """)).andExpect(status().isOk()));
        assertThat(saved.path("topics").findValuesAsString("name")).containsExactly("交通", "社會住宅");
        JsonNode reread = json(mvc.perform(get("/api/v1/projects/{id}", id)).andExpect(status().isOk()));
        assertThat(reread.path("topics").get(1).path("source").asString()).isEqualTo("USER");

        // 上傳到這個專案
        JsonNode uploaded = json(mvc.perform(multipart("/api/v1/documents")
                .file(new MockMultipartFile("file", "a.pdf", "application/pdf", pdf("project")))
                .param("projectId", id)).andExpect(status().isAccepted()));
        assertThat(uploaded.path("projectId").asString()).isEqualTo(id);

        JsonNode all = json(mvc.perform(get("/api/v1/projects")).andExpect(status().isOk()));
        assertThat(all.findValuesAsString("name")).contains("預設專案", "北北基桃比較");
    }

    @Test
    void rejectsInvalidInput() throws Exception {
        mvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"未知領域\",\"domain\":\"nope\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"  \",\"domain\":\"gov-statistics\"}")).andExpect(status().isBadRequest());
        String id = json(mvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"重複名稱\",\"domain\":\"gov-statistics\"}")).andExpect(status().isCreated()))
                .path("id").asString();
        mvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"重複名稱\",\"domain\":\"gov-statistics\"}")).andExpect(status().isConflict());

        // 議題：名稱重複、空白、超過 254 個（Jev Choice 上限 255，保留一個給「其他」）
        mvc.perform(put("/api/v1/projects/{id}/topics", id).contentType(MediaType.APPLICATION_JSON)
                .content("[{\"name\":\"交通\",\"source\":\"AI\"},{\"name\":\" 交通 \",\"source\":\"USER\"}]"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/v1/projects/{id}/topics", id).contentType(MediaType.APPLICATION_JSON)
                .content("[{\"name\":\"\",\"source\":\"USER\"}]")).andExpect(status().isBadRequest());
        // 「其他」保留給不屬於任何議題的切塊
        mvc.perform(put("/api/v1/projects/{id}/topics", id).contentType(MediaType.APPLICATION_JSON)
                .content("[{\"name\":\"其他\",\"source\":\"USER\"}]")).andExpect(status().isBadRequest());
        String tooMany = IntStream.range(0, 255).mapToObj(i -> "{\"name\":\"議題" + i + "\",\"source\":\"USER\"}")
                .collect(Collectors.joining(",", "[", "]"));
        mvc.perform(put("/api/v1/projects/{id}/topics", id).contentType(MediaType.APPLICATION_JSON).content(tooMany))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/v1/projects/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "b.pdf", "application/pdf", pdf("bad-project")))
                        .param("projectId", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
    }

    private static JsonNode json(org.springframework.test.web.servlet.ResultActions r) throws Exception {
        return JSON.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static byte[] pdf(String title) throws IOException {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            d.getDocumentInformation().setTitle(title);
            d.addPage(new PDPage());
            d.save(out);
            return out.toByteArray();
        }
    }

    @TestConfiguration
    static class Fakes {
        /** 固定回傳兩個建議的假 AI（不呼叫 LLM）。 */
        @Bean
        @Primary
        TopicSuggester fakeSuggester() {
            return new TopicSuggester(null) {
                @Override
                public List<TopicDefinition> suggest(DomainProfile domain, UUID projectId, String projectName) {
                    return List.of(new TopicDefinition("交通", "道路、捷運"), new TopicDefinition("長期照顧", "長照"));
                }
            };
        }
    }
}
