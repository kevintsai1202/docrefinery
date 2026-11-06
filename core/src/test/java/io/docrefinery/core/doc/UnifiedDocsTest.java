package io.docrefinery.core.doc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 分批解析結果的合併。
 */
class UnifiedDocsTest {

    private static final EngineInfo ENGINE = new EngineInfo("docling-serve", "1.38.2");

    @Test
    void mergesBatchesInPageOrderAndConcatenatesIssues() {
        UnifiedDoc batch2 = part(List.of(page(3), page(4)), List.of(new ParseIssue("x", "第 4 頁失敗", 4)));
        UnifiedDoc batch1 = part(List.of(page(1), page(2)), List.of());

        UnifiedDoc merged = UnifiedDocs.merge(List.of(batch2, batch1));

        assertThat(merged.pages()).extracting(Page::pageNo).containsExactly(1, 2, 3, 4);
        assertThat(merged.issues()).extracting(ParseIssue::message).containsExactly("第 4 頁失敗");
        assertThat(merged.sourceSha256()).isEqualTo("sha");
        assertThat(merged.sourceName()).isEqualTo("a.pdf");
        assertThat(merged.engine()).isEqualTo(ENGINE);
        assertThat(merged.schemaVersion()).isEqualTo(UnifiedDoc.CURRENT_SCHEMA_VERSION);
    }

    /** 批次之間頁碼重疊代表分批邏輯有錯，不可默默覆蓋。 */
    @Test
    void rejectsOverlappingPages() {
        assertThatThrownBy(() -> UnifiedDocs.merge(List.of(part(List.of(page(1), page(2)), List.of()),
                part(List.of(page(2)), List.of()))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("2");
    }

    @Test
    void rejectsBatchesFromDifferentSources() {
        UnifiedDoc other = new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "b.pdf", "other", ENGINE,
                Instant.now(), List.of(page(2)));

        assertThatThrownBy(() -> UnifiedDocs.merge(List.of(part(List.of(page(1)), List.of()), other)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsEmptyInput() {
        assertThatThrownBy(() -> UnifiedDocs.merge(List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    /** 單一批次合併後內容不變（parsedAt 除外）。 */
    @Test
    void singleBatchKeepsContent() {
        UnifiedDoc only = part(List.of(page(1)), List.of());

        assertThat(UnifiedDocs.merge(List.of(only)).pages()).isEqualTo(only.pages());
    }

    private static UnifiedDoc part(List<Page> pages, List<ParseIssue> issues) {
        return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "a.pdf", "sha", ENGINE,
                Instant.parse("2026-11-06T00:00:00Z"), pages, issues);
    }

    private static Page page(int no) {
        return new Page(no, 595.0, 842.0, List.of(
                new TextBlock("#/texts/" + no, no, null, false, TextRole.PARAGRAPH, "第 " + no + " 頁", null)));
    }
}
