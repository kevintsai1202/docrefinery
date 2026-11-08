package io.docrefinery.llm.rerank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import io.docrefinery.llm.audit.AiCallRecord;
import io.docrefinery.llm.audit.AuditSettings;
import io.docrefinery.llm.audit.Maskers;
import io.docrefinery.llm.audit.RetryPolicy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Voyage 重排：回應依 index 排回輸入順序、文字遮罩、稽核。
 * 回應格式依官方文件（https://docs.voyageai.com/reference/reranker-api）。
 */
class VoyageRerankerTest {

    @Test
    void scoresInInputOrderAndAudits() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        List<AiCallRecord> records = new ArrayList<>();
        VoyageReranker r = new VoyageReranker(builder.build(),
                new VoyageReranker.Settings("https://voyage", "k", "rerank-x"), records::add,
                Maskers.taiwanNationalId(), () -> new AuditSettings("default", false),
                () -> new RetryPolicy(3, Duration.ZERO, d -> { }));
        server.expect(requestTo("https://voyage/v1/rerank"))
                .andExpect(header("Authorization", "Bearer k"))
                .andExpect(jsonPath("$.model").value("rerank-x"))
                .andExpect(jsonPath("$.documents[1]").value("[身分證字號]"))
                .andRespond(withSuccess("""
                        {"data":[{"index":1,"relevance_score":0.2},{"index":0,"relevance_score":0.9}],
                         "usage":{"total_tokens":12}}""", MediaType.APPLICATION_JSON));

        assertThat(r.scores("勞參率", List.of("女性勞參率", "A123456789"), "c1")).containsExactly(0.9, 0.2);
        assertThat(records).singleElement().satisfies(rec -> {
            assertThat(rec.purpose()).isEqualTo("rerank");
            assertThat(rec.promptTokens()).isEqualTo(12);
            assertThat(rec.correlationId()).isEqualTo("c1");
        });
    }
}
