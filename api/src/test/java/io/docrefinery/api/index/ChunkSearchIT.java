package io.docrefinery.api.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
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
import io.docrefinery.pipeline.search.HybridSearch;
import io.docrefinery.pipeline.search.SearchResult;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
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
import org.springframework.jdbc.core.simple.JdbcClient;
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

/**
 * 上傳 → 解析 → 建索引（切塊、向量化、入 pgvector）→ 雙軌檢索 的全流程整合測試。
 * 解析引擎與向量模型用假實作（不呼叫 docling-serve、Voyage）；PostgreSQL（pgvector）與 RustFS 用 Testcontainers。
 */
@SpringBootTest(properties = {
        "docrefinery.worker.enabled=false",
        // 假金鑰只為了建立索引相關 Bean；向量模型由下方 @Primary 假實作取代，不會連線
        "docrefinery.ai.voyage.api-key=it-fake",
        "docrefinery.ai.llm.api-key=",
        "docrefinery.ai.jev.api-key="
})
@AutoConfigureMockMvc
@Testcontainers
class ChunkSearchIT {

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

    @Autowired
    MockMvc mvc;
    @Autowired
    ParseWorker parseWorker;
    @Autowired
    IndexWorker indexWorker;
    @Autowired
    HybridSearch search;
    @Autowired
    DocumentChunkStore store;
    @Autowired
    JdbcClient jdbc;

    @Test
    void parsedDocumentIsIndexedAndSearchableByBothTracks() throws Exception {
        mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "labor.pdf", "application/pdf", pdf(4))))
                .andExpect(status().isAccepted());
        assertThat(parseWorker.runOnce()).isTrue();
        UUID docId = jdbc.sql("SELECT id FROM parsed_document").query(UUID.class).single();
        assertThat(store.indexStatus(docId)).contains("PENDING");

        assertThat(indexWorker.runOnce()).isTrue();
        assertThat(indexWorker.runOnce()).isFalse();
        assertThat(store.indexStatus(docId)).contains("INDEXED");

        List<SearchResult> r = search.search(io.docrefinery.storage.chunk.SearchScope.tenant("default"), "失業", 10);

        // 兩軌都命中（內容含「失業」且語意相近）排第一；含「失業」但語意遠的仍排在向量單軌之前
        assertThat(r.get(0).hit().content()).contains("失業者尋職期間");
        assertThat(r.get(0).vectorHit()).isTrue();
        assertThat(r.get(0).keywordHit()).isTrue();
        assertThat(r.get(1).hit().content()).contains("失業率");
        assertThat(r.get(1).keywordHit()).isTrue();
        assertThat(r.get(2).hit().content()).contains("尋職管道");
        assertThat(r.get(2).keywordHit()).isFalse();
        // 溯源：檔名、頁碼、Block id、標題路徑
        assertThat(r.get(0).hit().sourceName()).isEqualTo("labor.pdf");
        assertThat(r.get(0).hit().pageFrom()).isEqualTo(2);
        assertThat(r.get(0).hit().blockIds()).containsExactly("#/texts/0", "#/texts/1");
        assertThat(r.get(0).hit().headingPath()).containsExactly("二、失業者");
        assertThat(jdbc.sql("SELECT DISTINCT embedding_model FROM document_chunk").query(String.class).single())
                .isEqualTo("fake:keyword");
    }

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
            return new FakeParser();
        }

        @Bean
        @Primary
        TextEmbedder fakeEmbedder() {
            return new KeywordEmbedder();
        }
    }

    /** 每頁一段固定內容的假解析器（模擬勞動統計報告）。 */
    static class FakeParser implements ParserAdapter {
        @Override
        public String engineName() {
            return "docling-serve";
        }

        @Override
        public UnifiedDoc parse(ParseSource source, ParseOptions options) {
            List<Page> pages = List.of(
                    page(1, "一、非典型工作", "非典型工作者 79.9 萬人。"),
                    page(2, "二、失業者", "失業者尋職期間平均 20 週。"),
                    page(3, null, "尋職管道以網路為主。"),
                    page(4, null, "失業率 3.4%。"));
            return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, source.fileName(), source.sha256(),
                    new EngineInfo("docling-serve", "fake"), Instant.now(), pages);
        }

        private static Page page(int no, String heading, String text) {
            TextBlock body = new TextBlock(heading == null ? "#/texts/0" : "#/texts/1", no, null, false,
                    TextRole.PARAGRAPH, text, null);
            List<io.docrefinery.core.doc.Block> blocks = heading == null ? List.of(body)
                    : List.of(new TextBlock("#/texts/0", no, null, false, TextRole.SECTION_HEADER, heading, 1), body);
            return new Page(no, 595.0, 842.0, blocks);
        }
    }

    /**
     * 確定性的假向量模型：第 0 維代表「尋職」語意、第 1 維代表其他，第 2 維是底值（避免零向量）。
     * 查詢一律視為「尋職」語意，讓測試能構造出「兩軌都中／只中向量／只中關鍵字」的情況。
     */
    static class KeywordEmbedder implements TextEmbedder {
        @Override
        public String modelId() {
            return "fake:keyword";
        }

        @Override
        public int dimensions() {
            return DocumentChunkStore.DIMENSIONS;
        }

        @Override
        public List<float[]> embedDocuments(List<String> texts) {
            return texts.stream().map(t -> vec(t.contains("尋職") ? 1 : 0, t.contains("尋職") ? 0 : 1)).toList();
        }

        @Override
        public float[] embedQuery(String query) {
            return vec(1, 0);
        }

        private static float[] vec(float a, float b) {
            float[] v = new float[DocumentChunkStore.DIMENSIONS];
            v[0] = a;
            v[1] = b;
            v[2] = 0.1f;
            return v;
        }
    }
}
