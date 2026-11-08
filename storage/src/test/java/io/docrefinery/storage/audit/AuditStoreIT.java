package io.docrefinery.storage.audit;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.storage.PostgresContainers;
import io.docrefinery.storage.StorageTestApplication;
import io.docrefinery.storage.document.DocumentEntity;
import io.docrefinery.storage.document.DocumentRepository;
import io.docrefinery.storage.document.ParsedDocumentEntity;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import io.docrefinery.storage.project.ProjectEntity;
import io.docrefinery.storage.project.ProjectRepository;
import io.docrefinery.storage.task.ParseTaskEntity;
import io.docrefinery.storage.task.ParseTaskRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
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
 * 稽核發現：重跑時同位置 upsert，保留人工覆核狀態；detail 改變時清掉原因重判；沒再出現的刪除；
 * 原因判斷不覆蓋人工覆核；指紋在表格變動時改變。
 */
@SpringBootTest(classes = StorageTestApplication.class)
@Testcontainers
class AuditStoreIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = PostgresContainers.create();

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);

    @Autowired
    AuditStore audit;
    @Autowired
    ParsedDocumentRepository parsed;
    @Autowired
    ParseTaskRepository tasks;
    @Autowired
    DocumentRepository uploads;
    @Autowired
    ProjectRepository projects;
    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM audit_finding").update();
        jdbc.sql("DELETE FROM document").update();
        jdbc.sql("DELETE FROM parse_task").update();
        jdbc.sql("DELETE FROM parsed_document").update();
        jdbc.sql("DELETE FROM project WHERE id <> ?").param(DocumentEntity.DEFAULT_PROJECT_ID).update();
    }

    @Test
    void replaceKeepsReviewAndRemovesStaleFindings() {
        UUID project = projects.save(ProjectEntity.of("default", "p", "gov-statistics", NOW)).getId();
        UUID doc = document(project);
        UUID table = table(doc);
        assertThat(audit.tables(project)).singleElement().satisfies(t -> assertThat(t.id()).isEqualTo(table));

        String fp = audit.fingerprint(project);
        audit.replace(project, List.of(finding(doc, table, 1, "{\"diff\": 1}"), finding(doc, table, 2, "{\"diff\": 2}")),
                fp, 1, NOW);
        List<AuditStore.Finding> first = audit.list(project, null, 10);
        assertThat(first).hasSize(2);
        assertThat(audit.unjudged(project, 10)).hasSize(2);
        AuditStore.Finding row1 = first.stream().filter(f -> f.row() == 1).findFirst().orElseThrow();
        AuditStore.Finding row2 = first.stream().filter(f -> f.row() == 2).findFirst().orElseThrow();
        audit.judge(row1.id(), "ROUNDING", 0.9, "AUTO_CLEARED");
        audit.review(row2.id(), "CONFIRMED", "原表 12 被解析成 1.2", NOW);
        // 原因判斷不覆蓋人工覆核
        audit.judge(row2.id(), "ROUNDING", 0.9, "AUTO_CLEARED");
        assertThat(audit.counts(project)).containsEntry("AUTO_CLEARED", 1).containsEntry("CONFIRMED", 1);

        // 重跑：row 1 detail 不變（保留原因）、row 2 detail 改變（原因清掉、狀態保留）、row 3 新增
        audit.replace(project, List.of(finding(doc, table, 1, "{\"diff\": 1}"), finding(doc, table, 2, "{\"diff\": 5}"),
                finding(doc, table, 3, "{\"diff\": 3}")), fp, 1, NOW);
        List<AuditStore.Finding> second = audit.list(project, null, 10);
        assertThat(second).hasSize(3);
        AuditStore.Finding again1 = second.stream().filter(f -> f.row() == 1).findFirst().orElseThrow();
        AuditStore.Finding again2 = second.stream().filter(f -> f.row() == 2).findFirst().orElseThrow();
        assertThat(again1.id()).isEqualTo(row1.id());
        assertThat(again1.cause()).isEqualTo("ROUNDING");
        assertThat(again2.status()).isEqualTo("CONFIRMED");
        assertThat(again2.cause()).isNull();
        assertThat(again2.note()).isEqualTo("原表 12 被解析成 1.2");

        // 自動排除的數字變了 → 回到待覆核、原因清掉重判
        audit.replace(project, List.of(finding(doc, table, 1, "{\"diff\": 9}"), finding(doc, table, 3, "{\"diff\": 3}")),
                fp, 1, NOW);
        AuditStore.Finding changed1 = audit.list(project, null, 10).stream().filter(f -> f.row() == 1).findFirst()
                .orElseThrow();
        assertThat(changed1.status()).isEqualTo("OPEN");
        assertThat(changed1.cause()).isNull();

        // 沒再出現的刪除
        audit.replace(project, List.of(finding(doc, table, 3, "{\"diff\": 3}")), fp, 1, NOW);
        assertThat(audit.list(project, null, 10)).extracting(AuditStore.Finding::row).containsExactly(3);
        assertThat(audit.ranFingerprint(project)).contains(fp);
        assertThat(audit.runInfo(project)).get().satisfies(m -> assertThat(m.get("findings")).isEqualTo(1));

        // 表格變動 → 指紋不同
        jdbc.sql("UPDATE doc_table SET fact_count = fact_count + 1 WHERE id = ?").param(table).update();
        assertThat(audit.fingerprint(project)).isNotEqualTo(fp);
    }

    private static AuditStore.NewFinding finding(UUID doc, UUID table, int row, String detail) {
        return new AuditStore.NewFinding(table, doc, "#/tables/0", 1, AuditStore.SUM_MISMATCH, "ROW", row, 1, detail);
    }

    // ---------- 測試資料 ----------

    private UUID document(UUID projectId) {
        UUID parsedId = parsed.save(ParsedDocumentEntity.of("default", UUID.randomUUID().toString().replace("-", "")
                + "0".repeat(32), "a.pdf", "docling", "1", "1.4", 1, 0, "{}", NOW)).getId();
        UUID taskId = tasks.save(ParseTaskEntity.parsedFromCache("default", "a.pdf", "a".repeat(64), "application/pdf", 1,
                "sources/x", "docling", parsedId, 1, NOW)).getId();
        UUID id = uploads.save(DocumentEntity.of("default", projectId, "a.pdf", "application/pdf", 1, "a".repeat(64),
                taskId, NOW)).getId();
        jdbc.sql("UPDATE document SET align_status = 'ALIGNED', table_parsed_id = ? WHERE id = ?")
                .params(parsedId, id).update();
        return id;
    }

    private UUID table(UUID documentId) {
        UUID id = UUID.randomUUID();
        UUID parsedId = jdbc.sql("SELECT table_parsed_id FROM document WHERE id = ?").param(documentId)
                .query(UUID.class).single();
        jdbc.sql("""
                INSERT INTO doc_table (id, document_id, parsed_id, ordinal, page_no, block_id, title, table_type,
                    type_source, type_confidence, header_rows, label_cols, fact_count, invalid_count, issues,
                    needs_review, created_at)
                VALUES (?, ?, ?, 0, 1, '#/tables/0', '表1', 'cross-tab', 'RULE', 0.9, 1, 1, 3, 0, '[]'::jsonb, false, ?)
                """).params(id, documentId, parsedId, Timestamp.from(NOW)).update();
        return id;
    }
}
