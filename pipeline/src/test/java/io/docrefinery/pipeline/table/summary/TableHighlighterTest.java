package io.docrefinery.pipeline.table.summary;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.pipeline.digest.DocumentDigester;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** highlights：LLM 只收摘要 JSON；輸出逐行去掉編號；Jev 依據不足標記待審；不修改輸入。 */
class TableHighlighterTest {

    @Test
    @SuppressWarnings("unchecked")
    void writesLinesAndChecksSupport() {
        List<String> prompts = new ArrayList<>();
        List<String> judged = new ArrayList<>();
        TableHighlighter h = new TableHighlighter((role, purpose, prompt) -> {
            prompts.add(prompt);
            return "1. 女性勞參率 51.95%\n- 25~44歲最高 96.18\n\n注意：欄名破碎";
        }, (summary, source) -> {
            judged.add(summary);
            return new DocumentDigester.Quality(0.4, 0.9);
        }, 0.5);
        Map<String, Object> summary = Map.of("version", 2, "title", "表1-2", "columns", List.of());

        Map<String, Object> out = h.highlight(summary);

        assertThat((List<String>) out.get("highlights"))
                .containsExactly("女性勞參率 51.95%", "25~44歲最高 96.18", "注意：欄名破碎");
        assertThat(out.get("highlightSupport")).isEqualTo(0.4);
        assertThat(out.get("highlightNeedsReview")).isEqualTo(true);
        assertThat(summary).doesNotContainKey("highlights");
        // 「注意」不送依據檢查
        assertThat(judged.get(0)).doesNotContain("注意");
        assertThat(prompts.get(0)).contains("\"title\":\"表1-2\"");
    }
}
