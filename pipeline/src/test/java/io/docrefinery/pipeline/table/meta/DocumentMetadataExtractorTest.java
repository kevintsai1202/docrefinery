package io.docrefinery.pipeline.table.meta;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 文件層 metadata：以政府報告封面與版權頁的實際寫法驗證規則（與內建預設樣式相同）。
 */
class DocumentMetadataExtractorTest {

    static final Map<String, List<String>> PATTERNS = Map.of(
            "title", List.of("((?:\\d{2,3}\\s*年(?:度)?\\s*)?[\\u4e00-\\u9fff0-9\\-~～][\\u4e00-\\u9fff0-9\\-~～ ]{1,40}?"
                    + "(?:調查報告|統計年報|統計|年報|報告))"),
            "publisher", List.of("(?:出版機關|發行機關|編\\s*印\\s*者?|出\\s*版)\\s*[:：]\\s*([\\u4e00-\\u9fff]{2,30})",
                    "([\\u4e00-\\u9fff]{2,20}(?:政府|部|署|局|處|總處|委員會)[\\u4e00-\\u9fff]{0,10}?)\\s*"
                            + "(?:中華民國\\s*\\d{2,3}\\s*年\\s*\\d{1,2}\\s*月\\s*)?(?:編印|出版)"),
            "publishDate", List.of("中華民國\\s*(\\d{2,3}\\s*年\\s*\\d{1,2}\\s*月)\\s*(?:編印|出版|印製)"),
            "period", List.of("資料時[間期]\\s*[:：]\\s*(?:中華民國\\s*)?(\\d{2,3}\\s*年(?:\\s*\\d{1,2}\\s*月)?)"));

    @Test
    void laborMinistryCover() {
        UnifiedDoc doc = doc("113年勞工生活及就業狀況 調查報告", "資料時間：113年 5月", "勞動部 中華民國 114年 1 月編印");

        DocumentMetadataExtractor.Metadata m = DocumentMetadataExtractor.extract(doc, PATTERNS, Map.of());

        assertThat(m.title()).isEqualTo("113年勞工生活及就業狀況 調查報告");
        assertThat(m.period()).isEqualTo("2024-05");
        assertThat(m.publishDate()).isEqualTo("2025-01");
        assertThat(m.publisher()).isEqualTo("勞動部");
        assertThat(m.region()).isNull();
        assertThat(m.evidence()).containsKeys("title", "period", "publishDate", "publisher");
    }

    @Test
    void cityReportHasRegion() {
        UnifiedDoc doc = doc("臺中市家庭收支訪問調查報告", "出版機關：臺中市政府主計處", "中華民國 112 年 10 月出版");

        DocumentMetadataExtractor.Metadata m = DocumentMetadataExtractor.extract(doc, PATTERNS,
                Map.of("臺中市", "臺中市", "台中市", "臺中市"));

        assertThat(m.publisher()).isEqualTo("臺中市政府主計處");
        assertThat(m.region()).isEqualTo("臺中市");
        assertThat(m.publishDate()).isEqualTo("2023-10");
    }

    private static UnifiedDoc doc(String... lines) {
        List<io.docrefinery.core.doc.Block> blocks = new java.util.ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            blocks.add(new TextBlock("t" + i, 1, null, false, TextRole.PARAGRAPH, lines[i], null));
        }
        return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "r.pdf", "sha", new EngineInfo("t", "1"),
                Instant.EPOCH, List.of(new Page(1, null, null, blocks)));
    }
}
