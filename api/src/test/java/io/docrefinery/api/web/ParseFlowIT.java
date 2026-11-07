package io.docrefinery.api.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.docrefinery.api.task.ClaimedTask;
import io.docrefinery.api.task.ParseWorker;
import io.docrefinery.api.task.TaskTransactions;
import io.docrefinery.core.task.TaskStatus;
import io.docrefinery.storage.task.ParseTaskEntity;
import io.docrefinery.storage.task.ParseTaskRepository;
import java.time.Duration;
import java.util.Optional;
import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.storage.ObjectStore;
import java.util.ArrayList;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.parse.ParseOptions;
import io.docrefinery.core.parse.ParseSource;
import io.docrefinery.core.parse.ParserAdapter;
import io.docrefinery.core.parse.ParserException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeEach;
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
 * 上傳 → 分批解析 → 查狀態 → 取結果 的全流程整合測試。
 * PostgreSQL、RustFS 用 Testcontainers；解析引擎以假實作取代（不需 docling-serve）。
 */
@SpringBootTest(properties = {
        "docrefinery.worker.enabled=false",
        "docrefinery.worker.batch-size=5",
        "docrefinery.worker.max-attempts=3"
})
@AutoConfigureMockMvc
@Testcontainers
class ParseFlowIT {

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
    org.springframework.jdbc.core.simple.JdbcClient jdbc;
    @Autowired
    ParseWorker worker;
    @Autowired
    FakeParser parser;
    @Autowired
    TaskTransactions tx;
    @Autowired
    ObjectStore objectStore;
    @Autowired
    ParseTaskRepository taskRepository;

    @BeforeEach
    void reset() {
        parser.calls.clear();
        parser.failOnceOn = null;
        // 清掉其他測試留下的待處理任務
        while (worker.runOnce()) {
            // 持續處理直到沒有任務
        }
        parser.calls.clear();
    }

    @Test
    void uploadParseInBatchesAndFetchResult() throws Exception {
        JsonNode uploaded = upload(pdf(12, "flow"));
        JsonNode task = uploaded.path("task");
        assertThat(task.path("status").asString()).isEqualTo("QUEUED");
        // 上傳當下就有文件 id（之後所有 API、稽核、查詢都用它）；尚未解析完成時查文件回 409
        String docId = uploaded.path("documentId").asString();
        assertThat(docId).isNotBlank();
        assertThat(uploaded.path("projectId").asString()).isEqualTo("00000000-0000-0000-0000-000000000001");
        mvc.perform(get("/api/v1/documents/{id}", docId)).andExpect(status().isConflict());

        assertThat(worker.runOnce()).isTrue();

        assertThat(parser.calls).containsExactly("1-5", "6-10", "11-12");
        JsonNode done = getTask(task.path("id").asString());
        assertThat(done.path("status").asString()).isEqualTo("PARSED");
        assertThat(done.path("totalPages").asInt()).isEqualTo(12);
        assertThat(done.path("pagesDone").asInt()).isEqualTo(12);

        assertThat(done.path("parsedDocumentId").asString()).isNotBlank();
        String unified = mvc.perform(get("/api/v1/documents/{id}/unified", docId))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode doc = JSON.readTree(unified);
        assertThat(doc.path("pages")).hasSize(12);
        assertThat(doc.path("schemaVersion").asString()).isEqualTo(UnifiedDoc.CURRENT_SCHEMA_VERSION);

        // 每批第一頁（1、6、11）各有一張圖：資料庫只存物件鍵，圖檔在物件儲存
        String sha = done.path("sourceSha256").asString();
        assertThat(unified).doesNotContain(FakeParser.IMAGE_BASE64);
        for (int page : new int[]{1, 6, 11}) {
            String key = "images/" + sha + "/p" + page + "-0.png";
            assertThat(unified).contains(key);
            assertThat(objectStore.get(key)).hasValueSatisfying(b -> assertThat(b).isEqualTo(FakeParser.IMAGE));
        }

        // Markdown：正文與指向取圖 API 的連結
        String md = mvc.perform(get("/api/v1/documents/{id}/markdown", docId))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/markdown"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(md).contains("<!-- page 12 -->", "第 12 頁", "(/api/v1/documents/" + docId + "/images/p6-0.png)");

        // 預覽：轉到線上檢視工具
        mvc.perform(get("/api/v1/documents/{id}/preview", docId))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/viewer/index.html?doc=" + docId));

        // 文件摘要：檢視工具的標頭與解析問題
        JsonNode summary = JSON.readTree(mvc.perform(get("/api/v1/documents/{id}", docId))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(summary.path("id").asString()).isEqualTo(docId);
        assertThat(summary.path("parsedDocumentId").asString()).isEqualTo(done.path("parsedDocumentId").asString());
        assertThat(summary.path("sourceName").asString()).isEqualTo("report.pdf");
        assertThat(summary.path("engine").asString()).isEqualTo("docling-serve");
        assertThat(summary.path("pageCount").asInt()).isEqualTo(12);
        assertThat(summary.path("schemaVersion").asString()).isEqualTo(UnifiedDoc.CURRENT_SCHEMA_VERSION);
        assertThat(summary.path("issues").isArray()).isTrue();

        // 取圖 API
        mvc.perform(get("/api/v1/documents/{id}/images/{file}", docId, "p1-0.png"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/png"))
                .andExpect(content().bytes(FakeParser.IMAGE));
        mvc.perform(get("/api/v1/documents/{id}/images/{file}", docId, "p99-0.png"))
                .andExpect(status().isNotFound());
        // 檔名只接受 p{頁}-{序號}.{副檔名}，擋掉路徑穿越與任意物件鍵
        mvc.perform(get("/api/v1/documents/{id}/images/{file}", docId, "..sources.png"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/documents/{id}/images/{file}", docId, "p1-0.exe"))
                .andExpect(status().isBadRequest());
    }

    /** 同一份檔案加入另一個專案：新文件、解析快取命中直接 PARSED，不呼叫引擎。 */
    @Test
    void reuploadToAnotherProjectHitsCache() throws Exception {
        byte[] file = pdf(3, "cache");
        JsonNode first = upload(file);
        worker.runOnce();
        parser.calls.clear();
        String other = JSON.readTree(mvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"另一專案\",\"domain\":\"gov-statistics\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asString();

        // 同一檔案加入另一個專案：新文件，解析結果（與切塊、向量）共用，不重新解析
        JsonNode second = JSON.readTree(mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "report.pdf", "application/pdf", file))
                        .param("projectId", other))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());

        assertThat(second.path("duplicate").asBoolean()).isFalse();
        assertThat(second.path("task").path("status").asString()).isEqualTo("PARSED");
        assertThat(second.path("task").path("parsedDocumentId").asString())
                .isEqualTo(getTask(first.path("task").path("id").asString()).path("parsedDocumentId").asString());
        assertThat(second.path("documentId").asString()).isNotEqualTo(first.path("documentId").asString());
        mvc.perform(get("/api/v1/documents/{id}", second.path("documentId").asString())).andExpect(status().isOk());
        assertThat(worker.runOnce()).isFalse();
        assertThat(parser.calls).isEmpty();
    }

    /** 同專案重複上傳，但既有文件的解析結果是舊結構版本：沿用同一文件 id，改指向新的解析任務重新解析。 */
    @Test
    void duplicateWithOutdatedParseIsReparsedUnderSameDocument() throws Exception {
        byte[] file = pdf(2, "outdated");
        JsonNode first = upload(file);
        worker.runOnce();
        jdbc.sql("UPDATE parsed_document SET schema_version = '0.9' WHERE source_sha256 = ?")
                .param(first.path("task").path("sourceSha256").asString()).update();

        JsonNode second = JSON.readTree(mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "report.pdf", "application/pdf", file)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

        assertThat(second.path("duplicate").asBoolean()).isTrue();
        assertThat(second.path("documentId").asString()).isEqualTo(first.path("documentId").asString());
        assertThat(second.path("task").path("id").asString()).isNotEqualTo(first.path("task").path("id").asString());
        assertThat(second.path("task").path("status").asString()).isEqualTo("QUEUED");
        assertThat(worker.runOnce()).isTrue();
        mvc.perform(get("/api/v1/documents/{id}", first.path("documentId").asString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schemaVersion").value(UnifiedDoc.CURRENT_SCHEMA_VERSION));
    }

    /** 同專案再上傳同一份（即使檔名不同）：回傳既有文件與任務，不新增。 */
    @Test
    void duplicateInSameProjectReturnsExistingDocument() throws Exception {
        byte[] file = pdf(2, "dup");

        JsonNode first = upload(file);
        // 同專案、同內容：不新增文件，回 200 與既有文件（原則：重複檔案不上傳）
        JsonNode second = JSON.readTree(mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "改名.pdf", "application/pdf", file)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

        assertThat(second.path("duplicate").asBoolean()).isTrue();
        assertThat(second.path("documentId").asString()).isEqualTo(first.path("documentId").asString());
        assertThat(second.path("task").path("id").asString()).isEqualTo(first.path("task").path("id").asString());
        assertThat(first.path("duplicate").asBoolean()).isFalse();
    }

    /** 第二批失敗：退回排隊、進度停在第 5 頁；重跑時只從第 6 頁續解析。 */
    @Test
    void failedBatchResumesOnRetry() throws Exception {
        parser.failOnceOn = "6-10";
        JsonNode task = upload(pdf(12, "retry")).path("task");
        String id = task.path("id").asString();

        worker.runOnce();
        JsonNode afterFailure = getTask(id);
        assertThat(afterFailure.path("status").asString()).isEqualTo("QUEUED");
        assertThat(afterFailure.path("pagesDone").asInt()).isEqualTo(5);
        assertThat(afterFailure.path("lastError").asString()).contains("逾時");

        parser.calls.clear();
        worker.runOnce();

        assertThat(parser.calls).containsExactly("6-10", "11-12");
        assertThat(getTask(id).path("status").asString()).isEqualTo("PARSED");
    }

    /**
     * worker 當掉的復原路徑：租約過期且嘗試次數用完的任務轉 FAILED，
     * 同一次認領要繼續找到下一筆可處理的任務（不可回傳已失敗那筆或丟例外）。
     */
    @Test
    void staleExhaustedTaskFailsAndNextTaskIsClaimed() {
        Instant past = Instant.now().minus(Duration.ofHours(2));
        ParseTaskEntity stale = ParseTaskEntity.queued("default", "stale.pdf", "stale-sha", "application/pdf", 1,
                "sources/stale-sha", "docling-serve", 5, 3, past.minusSeconds(60));
        for (int i = 0; i < 3; i++) {
            stale.startParsing(past, Duration.ofMinutes(20));
        }
        taskRepository.save(stale);
        ParseTaskEntity fresh = taskRepository.save(ParseTaskEntity.queued("default", "fresh.pdf", "fresh-sha",
                "application/pdf", 1, "sources/fresh-sha", "docling-serve", 5, 3, Instant.now()));

        Optional<ClaimedTask> claimed = tx.claimNext();

        assertThat(claimed).map(ClaimedTask::id).contains(fresh.getId());
        ParseTaskEntity failed = taskRepository.findById(stale.getId()).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(TaskStatus.FAILED);
        assertThat(failed.getLastError()).contains("租約");
        // 清理：刪除兩筆測試任務（原始檔不存在，留著會干擾其他測試的 worker）
        taskRepository.deleteById(stale.getId());
        taskRepository.deleteById(fresh.getId());
    }

    @Test
    void unknownTaskIs404() throws Exception {
        mvc.perform(get("/api/v1/tasks/{id}", "00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound());
    }

    @Test
    void unknownDocumentPreviewMarkdownAndImageAre404() throws Exception {
        String id = "00000000-0000-0000-0000-000000000000";
        mvc.perform(get("/api/v1/documents/{id}/preview", id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/documents/{id}", id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/documents/{id}/markdown", id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/documents/{id}/images/{file}", id, "p1-0.png")).andExpect(status().isNotFound());
    }

    @Test
    void emptyFileIs400() throws Exception {
        mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0])))
                .andExpect(status().isBadRequest());
    }

    /** 內容不是支援的格式（不論副檔名與 Content-Type）：415，訊息說明支援哪些格式。 */
    @Test
    void unsupportedContentIs415() throws Exception {
        String body = mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "virus.pdf", "application/pdf",
                                "MZ 不是 PDF".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isUnsupportedMediaType())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("PDF");
    }

    private JsonNode upload(byte[] content) throws Exception {
        String body = mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "report.pdf", "application/pdf", content)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.documentId").exists())
                .andExpect(jsonPath("$.task.id").exists())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body);
    }

    private JsonNode getTask(String id) throws Exception {
        return JSON.readTree(mvc.perform(get("/api/v1/tasks/{id}", id))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    /** 產生指定頁數的 PDF；title 讓不同測試的檔案雜湊不同。 */
    private static byte[] pdf(int pages, String title) throws IOException {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            d.getDocumentInformation().setTitle(title);
            for (int i = 0; i < pages; i++) {
                d.addPage(new PDPage());
            }
            d.save(out);
            return out.toByteArray();
        }
    }

    @TestConfiguration
    static class FakeParserConfig {
        @Bean
        @Primary
        FakeParser fakeParser() {
            return new FakeParser();
        }
    }

    /** 假引擎：依頁範圍產生頁面；可指定某範圍第一次呼叫失敗。 */
    static class FakeParser implements ParserAdapter {
        /** 假圖片內容與其 base64。 */
        static final byte[] IMAGE = {(byte) 0x89, 'P', 'N', 'G'};
        static final String IMAGE_BASE64 = java.util.Base64.getEncoder().encodeToString(IMAGE);
        final List<String> calls = new CopyOnWriteArrayList<>();
        volatile String failOnceOn;

        @Override
        public String engineName() {
            return "docling-serve";
        }

        @Override
        public UnifiedDoc parse(ParseSource source, ParseOptions options) {
            String range = options.firstPage() + "-" + options.lastPage();
            calls.add(range);
            if (range.equals(failOnceOn)) {
                failOnceOn = null;
                throw new ParserException("docling-serve", "第 6 頁起逾時");
            }
            List<Page> pages = new ArrayList<>(IntStream.rangeClosed(options.firstPage(), options.lastPage())
                    .mapToObj(n -> new Page(n, 595.0, 842.0, List.of(new TextBlock("#/texts/0", n, null, false,
                            TextRole.PARAGRAPH, "第 " + n + " 頁", null))))
                    .toList());
            // 每批第一頁附一張內嵌圖片（模擬 Docling image_export_mode=embedded）
            Page first = pages.getFirst();
            pages.set(0, new Page(first.pageNo(), 595.0, 842.0, List.of(first.blocks().getFirst(),
                    new ImageBlock("#/pictures/0", first.pageNo(), null, false, "image/png", IMAGE_BASE64,
                            null, "圖"))));
            return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, source.fileName(), source.sha256(),
                    new EngineInfo("docling-serve", "fake"), Instant.now(), pages);
        }
    }
}
