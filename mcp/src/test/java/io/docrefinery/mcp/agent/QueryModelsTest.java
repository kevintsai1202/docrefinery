package io.docrefinery.mcp.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.pipeline.retrieval.RetrievalModels;
import org.junit.jupiter.api.Test;

/** 回答來源帶內容（前端點引用直接看）：長內容截斷，短內容原樣。 */
class QueryModelsTest {

    @Test
    void 來源內容超過上限截斷() {
        String longText = "表".repeat(QueryModels.Source.MAX_TEXT + 50);
        QueryModels.Source s = QueryModels.Source.of(1,
                new RetrievalModels.Context("FACTS", null, null, 1, 1, "勞參率", longText, 10));
        assertThat(s.text()).hasSize(QueryModels.Source.MAX_TEXT + 1).endsWith("…");
        assertThat(QueryModels.Source.of(2, new RetrievalModels.Context("FACTS", null, null, 1, 1, null, "短", 1)).text())
                .isEqualTo("短");
    }
}
