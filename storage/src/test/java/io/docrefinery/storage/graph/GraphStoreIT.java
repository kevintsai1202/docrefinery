package io.docrefinery.storage.graph;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.storage.PostgresContainers;
import io.docrefinery.storage.StorageTestApplication;
import io.docrefinery.storage.document.DocumentEntity;
import io.docrefinery.storage.document.ParsedDocumentEntity;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 輕量圖：由文件、表格、事實、文件資訊、議題歸類以 SQL 建出節點與邊；重建冪等；不同專案互不影響；
 * 指紋在資料變動時改變；可依地區節點找回相連的文件。
 */
@SpringBootTest(classes = StorageTestApplication.class)
@Testcontainers
class GraphStoreIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = PostgresContainers.create();

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);

    @Autowired
    GraphStore graph;
    @Autowired
    ParsedDocumentRepository parsed;
    @Autowired
    io.docrefinery.storage.task.ParseTaskRepository tasks;
    @Autowired
    io.docrefinery.storage.document.DocumentRepository uploads;
    @Autowired
    io.docrefinery.storage.project.ProjectRepository projects;
    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM graph_node").update();
        jdbc.sql("DELETE FROM document").update();
        jdbc.sql("DELETE FROM parse_task").update();
        jdbc.sql("DELETE FROM parsed_document").update();
        jdbc.sql("DELETE FROM project WHERE id <> ?").param(DocumentEntity.DEFAULT_PROJECT_ID).update();
    }

    @Test
    void buildsNodesAndEdgesFromExistingData() {
        UUID project = project("p");
        UUID other = project("other");
        UUID taichung = document(project, "taichung.pdf");
        UUID national = document(project, "national.pdf");
        nationalDoc = national;
        document(other, "x.pdf");
        jdbc.sql("""
                INSERT INTO document_metadata (document_id, period, region, fields, updated_at)
                VALUES (?, '2022', '臺中市', '{}'::jsonb, ?)
                """).params(taichung, java.sql.Timestamp.from(NOW)).update();
        jdbc.sql("""
                INSERT INTO project_table_category (id, project_id, code, name, keywords, expected_dimensions, ordinal,
                    source, updated_at)
                VALUES (?, ?, 'income', '家庭收支', '[]'::jsonb, '[]'::jsonb, 0, 'USER', ?)
                """).params(UUID.randomUUID(), project, java.sql.Timestamp.from(NOW)).update();
        UUID t1 = table(taichung, "表1 所得", "income");
        UUID t2 = table(national, "表2 所得", "income");
        fact(t1, taichung, "可支配所得", "2022", "臺中市");
        fact(t1, taichung, "可支配所得", "2021", "臺中市");
        fact(t2, national, "可支配所得", "2023", null);
        fact(t2, national, "可支配所得", "2023", "高雄市");

        String fp = graph.fingerprint(project);
        GraphStore.Build b = graph.rebuild(project, fp, NOW);

        Map<String, Integer> c = graph.counts(project);
        assertThat(c).containsEntry("DOCUMENT", 2).containsEntry("TABLE", 2).containsEntry("CATEGORY", 1)
                .containsEntry("INDICATOR", 1).containsEntry("REGION", 2).containsEntry("PERIOD", 3)
                .containsEntry("edge:HAS_TABLE", 2).containsEntry("edge:IN_CATEGORY", 2)
                .containsEntry("edge:MEASURES", 2);
        // 地區：表格→地區（事實）＋文件→地區（文件資訊）
        assertThat(c.get("edge:COVERS_REGION")).isEqualTo(3);
        assertThat(b.nodes()).isEqualTo(11);
        // 表格→指標的權重＝事實筆數
        GraphStore.Node indicator = graph.find(project, "INDICATOR", "可支配所得").orElseThrow();
        assertThat(graph.neighbors(indicator.id(), 10)).extracting(GraphStore.Neighbor::weight)
                .containsExactlyInAnyOrder(2.0, 2.0);
        // 地區節點找回相連的文件（臺中市：直接連線＋經表格）
        GraphStore.Node tc = graph.find(project, "REGION", "臺中市").orElseThrow();
        assertThat(graph.documentsLinkedTo(tc.id(), 5)).containsExactly(taichung);
        // 搜尋節點（不分大小寫、部分比對）
        assertThat(graph.search(project, "支配", 10)).extracting(GraphStore.Node::kind).containsExactly("INDICATOR");
        // 表格節點隱藏時：文件→表格→指標 併成 文件→指標（權重加總）
        GraphStore.Node nationalNode = graph.find(project, "DOCUMENT", nationalId().toString()).orElseThrow();
        assertThat(graph.collapsedEdges(List.of(nationalNode.id(), indicator.id())))
                .singleElement().satisfies(e -> {
                    assertThat(e.kind()).isEqualTo("MEASURES");
                    assertThat(e.weight()).isEqualTo(2.0);
                });
        // 另一個專案沒有被建進來
        assertThat(graph.counts(other)).isEmpty();
        // 冪等：再建一次數量相同；指紋已記錄
        graph.rebuild(project, fp, NOW);
        assertThat(graph.counts(project)).isEqualTo(c);
        assertThat(graph.builtFingerprint(project)).contains(fp);
        // 資料變動 → 指紋不同
        fact(t2, national, "可支配所得", "2024", null);
        jdbc.sql("UPDATE doc_table SET fact_count = fact_count + 1 WHERE id = ?").param(t2).update();
        assertThat(graph.fingerprint(project)).isNotEqualTo(fp);
    }

    /** 全國文件 id（collapsedEdges 斷言用）。 */
    private UUID nationalDoc;

    private UUID nationalId() {
        return nationalDoc;
    }

    // ---------- 測試資料 ----------

    private UUID project(String name) {
        return projects.save(io.docrefinery.storage.project.ProjectEntity.of("default", name, "gov-statistics", NOW))
                .getId();
    }

    private UUID document(UUID projectId, String name) {
        UUID parsedId = parsed.save(ParsedDocumentEntity.of("default", UUID.randomUUID().toString().replace("-", "")
                + "0".repeat(32), name, "docling", "1", "1.4", 1, 0, "{}", NOW)).getId();
        UUID taskId = tasks.save(io.docrefinery.storage.task.ParseTaskEntity.parsedFromCache("default", name,
                "a".repeat(64), "application/pdf", 1, "sources/x", "docling", parsedId, 1, NOW)).getId();
        UUID id = uploads.save(DocumentEntity.of("default", projectId, name, "application/pdf", 1, "a".repeat(64),
                taskId, NOW)).getId();
        jdbc.sql("UPDATE document SET align_status = 'ALIGNED', table_parsed_id = ? WHERE id = ?")
                .params(parsedId, id).update();
        return id;
    }

    private UUID table(UUID documentId, String title, String category) {
        UUID id = UUID.randomUUID();
        UUID parsedId = jdbc.sql("SELECT table_parsed_id FROM document WHERE id = ?").param(documentId)
                .query(UUID.class).single();
        jdbc.sql("""
                INSERT INTO doc_table (id, document_id, parsed_id, ordinal, page_no, block_id, title, table_type,
                    type_source, type_confidence, header_rows, label_cols, fact_count, invalid_count, issues,
                    needs_review, created_at, category_code)
                VALUES (?, ?, ?, (SELECT count(*) FROM doc_table WHERE document_id = ?), 1, '#/tables/0', ?, 'cross-tab',
                    'RULE', 0.9, 1, 1, 0, 0, '[]'::jsonb, false, ?, ?)
                """).params(id, documentId, parsedId, documentId, title, java.sql.Timestamp.from(NOW), category).update();
        return id;
    }

    private void fact(UUID tableId, UUID documentId, String indicator, String period, String region) {
        jdbc.sql("""
                INSERT INTO table_fact (table_id, document_id, row_no, col_no, row_labels, col_labels, period, raw,
                    valid, dimensions, is_total, indicator)
                VALUES (?, ?, (SELECT count(*) FROM table_fact WHERE table_id = ?), 1, '[]'::jsonb, '[]'::jsonb, ?, '1',
                    true, CAST(? AS jsonb), false, ?)
                """).params(tableId, documentId, tableId, period,
                region == null ? "{}" : "{\"region\":\"" + region + "\"}", indicator).update();
        jdbc.sql("UPDATE doc_table SET fact_count = fact_count + 1 WHERE id = ?").param(tableId).update();
    }

    @SuppressWarnings("unused")
    private static List<String> none() {
        return List.of();
    }
}
