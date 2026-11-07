package io.docrefinery.llm.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 稽核關聯 ID 帶種類前綴，查 ai_call_log 時分得出是文件、解析結果還是專案。
 */
class CorrelationIdsTest {

    @Test
    void prefixesKind() {
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000009");

        assertThat(CorrelationIds.document(id)).isEqualTo("document:" + id);
        assertThat(CorrelationIds.parsed(id)).isEqualTo("parsed:" + id);
        assertThat(CorrelationIds.project(id)).isEqualTo("project:" + id);
    }
}
