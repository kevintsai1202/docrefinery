package io.docrefinery.api.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.docrefinery.api.task.ParseWorker;
import io.docrefinery.core.storage.ObjectStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
 * 對真實 docling-serve 的全流程測試：樣本報告第 16–17 頁另存成 2 頁 PDF，每批 1 頁，
 * 驗證分批解析與合併。PostgreSQL、RustFS 用 Testcontainers（不碰 compose 的開發資料庫）。
 *
 * <p>只在設定 {@code DOCLING_URL} 時執行（PowerShell 7）：
 * <pre>
 * $env:DOCLING_URL = 'http://localhost:5001'
 * mvn -pl api -am clean test "-Dtest=ParseFlowLiveTest" "-Dsurefire.failIfNoSpecifiedTests=false"
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "DOCLING_URL", matches = ".+")
@SpringBootTest(properties = {
        "docrefinery.worker.enabled=false",
        "docrefinery.worker.batch-size=1"
})
@AutoConfigureMockMvc
@Testcontainers
class ParseFlowLiveTest {

    private static final Path SAMPLE = Path.of("..", "samples", "raw", "114-manpower-utilization-survey.pdf");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    @Container
    static final GenericContainer<?> RUSTFS = new GenericContainer<>("rustfs/rustfs:1.0.4")
            .withExposedPorts(9000)
            .withEnv("RUSTFS_ACCESS_KEY", "it-access")
            .withEnv("RUSTFS_SECRET_KEY", "it-secret-key")
            .waitingFor(Wait.forHttp("/health").forPort(9000).forStatusCode(200));

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("docrefinery.docling.base-url", () -> System.getenv("DOCLING_URL"));
        r.add("docrefinery.s3.endpoint", () -> "http://" + RUSTFS.getHost() + ":" + RUSTFS.getMappedPort(9000));
        r.add("docrefinery.s3.access-key", () -> "it-access");
        r.add("docrefinery.s3.secret-key", () -> "it-secret-key");
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    ParseWorker worker;
    @Autowired
    ObjectStore objectStore;

    @Test
    void parsesTwoPageExtractInTwoBatches() throws Exception {
        Assumptions.assumeTrue(Files.exists(SAMPLE), "找不到樣本 PDF：" + SAMPLE.toAbsolutePath());
        byte[] pdf = extractPages(SAMPLE, 16, 17);

        String body = mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "p16-17.pdf", "application/pdf", pdf)))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        String taskId = JSON.readTree(body).path("id").asString();

        assertThat(worker.runOnce()).isTrue();

        JsonNode task = JSON.readTree(mvc.perform(get("/api/v1/tasks/{id}", taskId))
                .andReturn().getResponse().getContentAsString());
        assertThat(task.path("status").asString()).as("lastError=%s", task.path("lastError")).isEqualTo("PARSED");
        assertThat(task.path("totalPages").asInt()).isEqualTo(2);

        String unified = mvc.perform(get("/api/v1/documents/{id}/unified", task.path("documentId").asString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        Files.createDirectories(Path.of("target", "m2a-output"));
        Files.writeString(Path.of("target", "m2a-output", "p16-17.unified.json"), unified);

        JsonNode doc = JSON.readTree(unified);
        assertThat(doc.path("pages")).hasSize(2);
        assertThat(doc.path("pages").get(0).path("pageNo").asInt()).isEqualTo(1);
        assertThat(doc.path("pages").get(1).path("pageNo").asInt()).isEqualTo(2);
        assertThat(doc.path("engine").path("version").asString()).isNotBlank();
        // 第 1 頁（原第 16 頁）有表 1
        assertThat(doc.toString()).contains("\"type\":\"table\"");
        // 抽出的圖片一律在物件儲存，解析結果只留物件鍵
        int images = 0;
        for (JsonNode page : doc.path("pages")) {
            for (JsonNode block : page.path("blocks")) {
                if ("image".equals(block.path("type").asString())) {
                    images++;
                    assertThat(block.path("dataBase64").isNull()).isTrue();
                    String key = block.path("sourceRef").asString();
                    assertThat(key).startsWith("images/");
                    assertThat(objectStore.exists(key)).as(key).isTrue();
                }
            }
        }
        assertThat(images).as("第 17 頁應有圖片").isPositive();

        // Markdown 與預覽頁：表 1 以表格呈現、圖片連到取圖 API
        String docId = task.path("documentId").asString();
        String md = mvc.perform(get("/api/v1/documents/{id}/markdown", docId))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        Files.writeString(Path.of("target", "m2a-output", "p16-17.md"), md);
        assertThat(md).contains("**表1", "| --- |", "/api/v1/documents/" + docId + "/images/p2-0.png");
        mvc.perform(get("/api/v1/documents/{id}/preview", docId)).andExpect(status().isOk());
    }

    /** 從 PDF 取出指定頁另存成新 PDF（頁碼 1 起、含頭尾）。 */
    private static byte[] extractPages(Path pdf, int first, int last) throws IOException {
        try (PDDocument src = Loader.loadPDF(pdf.toFile());
             PDDocument out = new PDDocument();
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            for (int i = first; i <= last; i++) {
                out.importPage(src.getPage(i - 1));
            }
            out.save(bytes);
            return bytes.toByteArray();
        }
    }
}
