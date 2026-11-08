package io.docrefinery.api.table;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.docrefinery.api.task.ParseWorker;
import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.parse.ParseOptions;
import io.docrefinery.core.parse.ParseSource;
import io.docrefinery.core.parse.ParserAdapter;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 表格入庫全流程（M3）：政府統計專案上傳 → 解析 → 表格入庫（規則分類，不用 Jev）→ API 查表格與事實 →
 * SQL 查領域檢視 v_fact_gov_statistics；預設專案（沒有領域）標記 SKIPPED。
 * 解析器用假實作；PostgreSQL 與 RustFS 用 Testcontainers。
 */
@SpringBootTest(properties = {"docrefinery.worker.enabled=false", "docrefinery.ai.jev.api-key=", "docrefinery.ai.llm.api-key="})
@AutoConfigureMockMvc
@Testcontainers
class TableFlowIT {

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
    TableWorker tableWorker;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    TableAlignWorker alignWorker;

    @Test
    void statisticalTablesAreStoredAsFacts() throws Exception {
        String projectId = json(mvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"統計表測試\",\"domain\":\"gov-statistics\"}")).andExpect(status().isCreated()))
                .path("id").asString();
        String docId = json(mvc.perform(multipart("/api/v1/documents")
                .file(new MockMultipartFile("file", "r.pdf", "application/pdf", pdf(1)))
                .param("projectId", projectId)).andExpect(status().isAccepted())).path("documentId").asString();

        // 解析前不會入庫
        assertThat(tableWorker.runOnce()).isFalse();
        assertThat(parseWorker.runOnce()).isTrue();
        assertThat(tableWorker.runOnce()).isTrue();
        assertThat(tableWorker.runOnce()).isFalse();

        JsonNode tables = json(mvc.perform(get("/api/v1/documents/{id}/tables", docId)).andExpect(status().isOk()));
        assertThat(tables.path("status").asString()).isEqualTo("EXTRACTED");
        JsonNode t = tables.path("tables").get(0);
        assertThat(t.path("title").asString()).startsWith("表1");
        assertThat(t.path("tableType").asString()).isEqualTo("indicator-trend");
        assertThat(t.path("typeSource").asString()).isEqualTo("RULE");
        assertThat(t.path("factCount").asInt()).isEqualTo(8);
        assertThat(t.path("pageNo").asInt()).isEqualTo(1);

        JsonNode facts = json(mvc.perform(get("/api/v1/tables/{id}/facts", t.path("id").asString()))
                .andExpect(status().isOk()));
        assertThat(facts).hasSize(8);

        // 跨檔彙總用的領域檢視：「性別 / 男性 (千人)」在 2025 年
        BigDecimal male2025 = jdbc.sql("""
                SELECT value FROM v_fact_gov_statistics
                WHERE row_label = '性別 / 男性 (千人)' AND period = '2025' AND document_id = CAST(? AS uuid)
                """).param(docId).query(BigDecimal.class).single();
        assertThat(male2025).isEqualByComparingTo("443");
        assertThat(jdbc.sql("SELECT unit FROM v_table_fact WHERE row_item = '男性 (千人)' AND period = '2025'")
                .query(String.class).single()).isEqualTo("千人");

        // 對齊（階段 B）：表名命中「非典型」→ 人力運用；「男性 (千人)」→ 性別＝男，千人換算成人
        assertThat(alignWorker.runOnce()).isTrue();
        assertThat(alignWorker.runOnce()).isFalse();
        assertThat(jdbc.sql("SELECT category_code FROM doc_table WHERE document_id = CAST(? AS uuid)").param(docId)
                .query(String.class).single()).isEqualTo("manpower");
        assertThat(jdbc.sql("""
                SELECT std_value FROM v_table_fact WHERE document_id = CAST(? AS uuid)
                  AND dimensions ->> 'sex' = '男' AND period = '2025'
                """).param(docId).query(BigDecimal.class).single()).isEqualByComparingTo("443000");
        // 對不到的標籤進待確認清單；接受「女性」→ 新增同義詞（已存在則不重複），之後自動重新對齊
        JsonNode candidates = json(mvc.perform(get("/api/v1/projects/{id}/schema/candidates", projectId))
                .andExpect(status().isOk()));
        assertThat(candidates.findValuesAsString("normalizedLabel")).contains("總就業人數", "年增率");
        mvc.perform(post("/api/v1/projects/{id}/schema/candidates/accept", projectId).param("actor", "王小明")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"總就業人數\",\"dimension\":\"sex\",\"value\":\"不分性別\"}"))
                .andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT align_status FROM document WHERE id = CAST(? AS uuid)").param(docId)
                .query(String.class).single()).isEqualTo("PENDING");
        assertThat(alignWorker.runOnce()).isTrue();
        assertThat(jdbc.sql("""
                SELECT count(*) FROM v_table_fact WHERE document_id = CAST(? AS uuid)
                  AND dimensions ->> 'sex' = '不分性別'
                """).param(docId).query(Long.class).single()).isEqualTo(2L);

        // 查詢 API：能查什麼 → 依維度查事實（附來源與指標）→ 彙總（依指標分開）→ 取來源
        JsonNode catalog = json(mvc.perform(get("/api/v1/projects/{id}/data/catalog", projectId))
                .andExpect(status().isOk()));
        assertThat(catalog.path("categories").findValuesAsString("category")).contains("manpower");
        assertThat(catalog.path("dimensions").findValues("values").toString()).contains("不分性別");
        JsonNode queried = json(mvc.perform(post("/api/v1/projects/{id}/data/query", projectId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"dimensions\":{\"sex\":[\"男\"]},\"periodFrom\":\"2025\"}"))
                .andExpect(status().isOk()));
        assertThat(queried.path("facts")).hasSize(1);
        JsonNode male = queried.path("facts").get(0);
        assertThat(male.path("value").decimalValue()).isEqualByComparingTo("443");
        assertThat(male.path("sourceName").asString()).isEqualTo("r.pdf");
        assertThat(male.path("pageNo").asInt()).isEqualTo(1);
        JsonNode groups = json(mvc.perform(post("/api/v1/projects/{id}/data/query", projectId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"groupBy\":[\"period\"],\"labelContains\":\"年增率\"}")).andExpect(status().isOk()));
        assertThat(groups.path("groups").findValuesAsString("indicator")).containsOnly("年增率");
        JsonNode source = json(mvc.perform(get("/api/v1/projects/{id}/data/facts/{f}/source", projectId,
                male.path("factId").asLong())).andExpect(status().isOk()));
        assertThat(source.path("raw").asString()).isEqualTo("443");
        assertThat(source.path("viewerUrl").asString()).contains(docId);
        // 指標解析（IT 沒有 Jev：依字面相近度排序；只有一個候選才自動採用）→ 用指標精確值查詢
        JsonNode resolved = json(mvc.perform(post("/api/v1/projects/{id}/data/indicators/resolve", projectId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"年增率是多少\"}"))
                .andExpect(status().isOk()));
        assertThat(resolved.path("ranked").get(0).path("candidate").path("indicator").asString()).isEqualTo("年增率");
        // 「總就業人數」已改為維度值，只剩一個指標 → 自動採用
        assertThat(resolved.path("autoSelected").asBoolean()).isTrue();
        JsonNode exact = json(mvc.perform(post("/api/v1/projects/{id}/data/query", projectId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"indicators\":[\"年增率\"]}"))
                .andExpect(status().isOk()));
        assertThat(exact.path("facts")).hasSize(2);
        assertThat(exact.path("facts").findValuesAsString("indicator")).containsOnly("年增率");

        // 處理時間軸：上傳、解析、表格入庫、對齊完成；沒有議題的專案歸類與摘要為略過
        JsonNode timeline = json(mvc.perform(get("/api/v1/documents/{id}/timeline", docId)).andExpect(status().isOk()));
        assertThat(timeline.findValuesAsString("stage"))
                .containsExactly("upload", "parse", "index", "digest", "classify", "summary", "table", "align");
        assertThat(timeline.get(1).path("status").asString()).isEqualTo("DONE");
        assertThat(timeline.get(4).path("status").asString()).isEqualTo("SKIPPED");
        assertThat(timeline.get(6).path("status").asString()).isEqualTo("DONE");
        assertThat(timeline.get(6).path("counts").path("facts").asInt()).isEqualTo(8);
        assertThat(timeline.get(7).path("status").asString()).isEqualTo("DONE");
        // 表格摘要 JSON：對齊後由程式產生，時間軸對齊階段有數量，表格詳情帶出各欄總計
        assertThat(timeline.get(7).path("counts").path("summaries").asInt()).isPositive();
        String anyTable = json(mvc.perform(get("/api/v1/documents/{id}/tables", docId)).andExpect(status().isOk()))
                .findValuesAsString("id").get(0);
        JsonNode tableSummary = json(mvc.perform(get("/api/v1/tables/{id}", anyTable)).andExpect(status().isOk()))
                .path("summary");
        assertThat(tableSummary.path("version").asInt())
                .isEqualTo(io.docrefinery.pipeline.table.summary.TableSummaryBuilder.VERSION);
        assertThat(tableSummary.path("columns").isArray()).isTrue();

        // 批次任務：接受候選標籤後自動建立「重新對齊」批次，進度由文件狀態推導；重新摘要（沒建索引的文件）不建批次
        JsonNode batches = json(mvc.perform(get("/api/v1/projects/{id}/batches", projectId)).andExpect(status().isOk()));
        assertThat(batches.findValuesAsString("kind")).contains("REALIGN");
        JsonNode realign = batches.get(batches.size() - 1);
        assertThat(realign.path("batch").path("createdBy").asString()).isEqualTo("王小明");
        assertThat(realign.path("total").asInt()).isEqualTo(1);
        assertThat(realign.path("done").asInt()).isEqualTo(1);
        assertThat(realign.path("batch").path("finishedAt").isNull()).isFalse();
        JsonNode created = json(mvc.perform(post("/api/v1/projects/{id}/batches", projectId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"REDIGEST\"}")).andExpect(status().isOk()));
        assertThat(created.path("documents").asInt()).isZero();
        mvc.perform(post("/api/v1/projects/{id}/batches", projectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"OTHER\"}")).andExpect(status().isBadRequest());

        // 抽樣核對：抽 3 筆 → 核對一筆 OK、一筆 WRONG（填正確值）→ 依文件統計正確率；再抽不會重複
        JsonNode sampled = json(mvc.perform(post("/api/v1/projects/{id}/checks/sample", projectId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"size\":3}")).andExpect(status().isOk()));
        assertThat(sampled.path("created").asInt()).isEqualTo(3);
        JsonNode pending = sampled.path("pending");
        assertThat(pending.get(0).path("viewerUrl").asString()).contains(docId);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put("/api/v1/projects/{id}/checks/{c}", projectId, pending.get(0).path("id").asString())
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"OK\",\"checker\":\"王小明\"}"))
                .andExpect(status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put("/api/v1/projects/{id}/checks/{c}", projectId, pending.get(1).path("id").asString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"WRONG\",\"corrected\":\"450\",\"checker\":\"王小明\"}"))
                .andExpect(status().isOk());
        JsonNode summary = json(mvc.perform(get("/api/v1/projects/{id}/checks/summary", projectId))
                .andExpect(status().isOk()));
        assertThat(summary.get(0).path("checked").asInt()).isEqualTo(2);
        assertThat(summary.get(0).path("accuracy").decimalValue()).isEqualByComparingTo("50.0");
        JsonNode again = json(mvc.perform(post("/api/v1/projects/{id}/checks/sample", projectId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"size\":100}")).andExpect(status().isOk()));
        assertThat(again.path("pending").size() + 2).isEqualTo(3 + again.path("created").asInt());

        // 不合法的維度代碼：400（條件不會拼進 SQL）
        mvc.perform(post("/api/v1/projects/{id}/data/query", projectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"dimensions\":{\"sex'; DROP TABLE x; --\":[\"男\"]}}"))
                .andExpect(status().isBadRequest());

        // 表格規則在設定頁調整：正規表示式有誤會被拒絕（400），不會存進資料庫
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put("/api/v1/settings/{key}", "table.rules.gov-statistics").contentType(MediaType.APPLICATION_JSON)
                .content("{\"value\":\"{\\\"unitPatterns\\\":[\\\"([\\\"]}\",\"actor\":\"測試\"}"))
                .andExpect(status().isBadRequest());

        // 預設專案（沒有領域）：不入庫，標記 SKIPPED
        String other = json(mvc.perform(multipart("/api/v1/documents")
                .file(new MockMultipartFile("file", "o.pdf", "application/pdf", pdf(2))))
                .andExpect(status().isAccepted())).path("documentId").asString();
        assertThat(parseWorker.runOnce()).isTrue();
        assertThat(tableWorker.runOnce()).isTrue();
        assertThat(json(mvc.perform(get("/api/v1/documents/{id}/tables", other))).path("status").asString())
                .isEqualTo("SKIPPED");

        // 檢視器專案檔案清單、附件清單與單一表格資料修正（PUT /api/v1/tables/{id}）
        JsonNode projDocs = json(mvc.perform(get("/api/v1/projects/{id}/documents", projectId))
                .andExpect(status().isOk()));
        assertThat(projDocs).hasSize(1);
        assertThat(projDocs.get(0).path("sourceName").asString()).isEqualTo("r.pdf");
        assertThat(projDocs.get(0).path("tableCount").asInt()).isEqualTo(1);

        JsonNode projAtts = json(mvc.perform(get("/api/v1/projects/{id}/attachments", projectId))
                .andExpect(status().isOk()));
        assertThat(projAtts.path("tables")).hasSize(1);

        String tableId = t.path("id").asString();
        JsonNode fullBefore = json(mvc.perform(get("/api/v1/tables/{id}", tableId))
                .andExpect(status().isOk()));
        assertThat(fullBefore.path("table").path("title").asString()).startsWith("表1");
        assertThat(fullBefore.path("rawTable").path("numRows").asInt()).isEqualTo(6);
        assertThat(fullBefore.path("facts")).hasSize(8);

        // 人工修正表格資料：將 2025 年男性數值從 443 改為 500，儲存後自動重新對齊（std_value 變為 500000）
        String updateBody = """
                {
                  "title": "表1 非典型工作者人數（已人工修正）",
                  "unit": "千人",
                  "tableType": "indicator-trend",
                  "categoryCode": "manpower",
                  "needsReview": false,
                  "facts": [
                    {
                      "rowNo": 4,
                      "colNo": 2,
                      "rowLabels": ["性別", "男性 (千人)"],
                      "colLabels": ["114年"],
                      "period": "2025",
                      "unit": "千人",
                      "raw": "500",
                      "value": 500,
                      "valid": true
                    }
                  ]
                }
                """;
        JsonNode fullAfter = json(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put("/api/v1/tables/{id}", tableId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(updateBody))
                .andExpect(status().isOk()));
        assertThat(fullAfter.path("table").path("title").asString()).isEqualTo("表1 非典型工作者人數（已人工修正）");
        assertThat(fullAfter.path("facts")).hasSize(1);
        assertThat(fullAfter.path("facts").get(0).path("value").decimalValue()).isEqualByComparingTo("500");
        assertThat(fullAfter.path("facts").get(0).path("stdValue").decimalValue()).isEqualByComparingTo("500000");
    }

    private static JsonNode json(ResultActions r) throws Exception {
        return JSON.readTree(r.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    /** 產生指定頁數的 PDF（頁數不同，內容雜湊就不同）。 */
    private static byte[] pdf(int pages) throws Exception {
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
        /** 每頁一個「表1」指標趨勢表：欄為年度，列有分組列「性別」。 */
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
                    String[][] grid = {
                            {"", "113年", "114年"},
                            {"總就業人數(千人)", "11 580", "11 635"},
                            {"年增率(%)", "0.63", "0.47"},
                            {"性別", "", ""},
                            {"男性 (千人)", "448", "443"},
                            {"女性 (千人)", "356", "356"}};
                    List<TableCell> cells = new ArrayList<>();
                    for (int r = 0; r < grid.length; r++) {
                        for (int c = 0; c < grid[r].length; c++) {
                            cells.add(new TableCell(r, c, 1, 1, grid[r][c], r == 0, c == 0));
                        }
                    }
                    int pages = options.lastPage() == null ? 1 : options.lastPage();
                    List<Page> out = new ArrayList<>();
                    for (int p = options.firstPage() == null ? 1 : options.firstPage(); p <= pages; p++) {
                        out.add(new Page(p, 612.0, 792.0, List.of(
                                new TextBlock("t" + p, p, null, false, TextRole.SECTION_HEADER,
                                        "表1 非典型工作者人數", 1),
                                new TableBlock("#/tables/" + p, p, new BBox(0.1, 0.2, 0.9, 0.6), false, grid.length,
                                        3, cells, null, null))));
                    }
                    return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, source.fileName(), source.sha256(),
                            new EngineInfo("docling-serve", "fake"), Instant.now(), out);
                }
            };
        }
    }
}
