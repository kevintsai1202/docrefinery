package io.docrefinery.llm.embedding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import io.docrefinery.llm.audit.AiCallException;
import io.docrefinery.llm.audit.AiCallRecord;
import io.docrefinery.llm.audit.AuditSettings;
import io.docrefinery.llm.audit.Maskers;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Voyage 向量化：文件／查詢分開、明確指定維度、分批、維度檢查、稽核。
 * 回應格式依官方文件（https://docs.voyageai.com/reference/embeddings-api）；尚無真實錄製（等 VOYAGE_API_KEY）。
 */
class VoyageEmbedderTest {

    private MockRestServiceServer server;
    private VoyageEmbedder voyage;
    private final List<AiCallRecord> records = new ArrayList<>();

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://voyage");
        server = MockRestServiceServer.bindTo(builder).build();
        voyage = new VoyageEmbedder(builder.build(), new VoyageSettings("https://voyage", "k", "voyage-4", 3, 2),
                records::add, Maskers.taiwanNationalId(), new AuditSettings("default", false), new io.docrefinery.llm.audit.RetryPolicy(3, java.time.Duration.ZERO, d -> { }));
    }

    @Test
    void embedsDocumentsInBatchesWithExplicitDimension() {
        server.expect(requestTo("https://voyage/v1/embeddings"))
                .andExpect(header("Authorization", "Bearer k"))
                .andExpect(jsonPath("$.model").value("voyage-4"))
                .andExpect(jsonPath("$.input_type").value("document"))
                .andExpect(jsonPath("$.output_dimension").value(3))
                .andExpect(jsonPath("$.input.length()").value(2))
                .andExpect(jsonPath("$.input[1]").value("[身分證字號]"))
                .andRespond(withSuccess(response(2), MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://voyage/v1/embeddings"))
                .andExpect(jsonPath("$.input.length()").value(1))
                .andRespond(withSuccess(response(1), MediaType.APPLICATION_JSON));

        List<float[]> vectors = voyage.embedDocuments(List.of("甲", "A123456789", "丙"));

        assertThat(vectors).hasSize(3).allSatisfy(v -> assertThat(v).hasSize(3));
        assertThat(records).hasSize(2).allSatisfy(r -> {
            assertThat(r.purpose()).isEqualTo("embed-document");
            assertThat(r.provider()).isEqualTo("voyage");
            assertThat(r.promptTokens()).isEqualTo(8);
        });
        assertThat(voyage.modelId()).isEqualTo("voyage:voyage-4");
        assertThat(voyage.dimensions()).isEqualTo(3);
    }

    @Test
    void embedQueryUsesQueryInputType() {
        server.expect(requestTo("https://voyage/v1/embeddings"))
                .andExpect(jsonPath("$.input_type").value("query"))
                .andRespond(withSuccess(response(1), MediaType.APPLICATION_JSON));

        assertThat(voyage.embedQuery("北北基桃交通")).hasSize(3);
    }

    /** 呼叫情境的關聯 ID（例如建索引時的解析結果 id）寫進稽核紀錄。 */
    @Test
    void recordsCorrelationIdFromContext() {
        server.expect(requestTo("https://voyage/v1/embeddings")).andRespond(withSuccess(response(1), MediaType.APPLICATION_JSON));

        io.docrefinery.llm.chat.AiCallContext.call("index", "parsed-9", () -> voyage.embedQuery("x"));

        assertThat(records.getFirst().correlationId()).isEqualTo("parsed-9");
    }

    /** 5xx 重試；重試中成功就回傳。 */
    @Test
    void retriesServerError() {
        server.expect(requestTo("https://voyage/v1/embeddings"))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withServerError());
        server.expect(requestTo("https://voyage/v1/embeddings")).andRespond(withSuccess(response(1), MediaType.APPLICATION_JSON));

        assertThat(voyage.embedQuery("x")).hasSize(3);
        assertThat(records).extracting(AiCallRecord::status)
                .containsExactly(AiCallRecord.Status.FAILED, AiCallRecord.Status.SUCCESS);
    }

    /** 回傳維度與設定不符要失敗（避免寫進索引才發現）。 */
    @Test
    void rejectsWrongDimension() {
        server.expect(requestTo("https://voyage/v1/embeddings")).andRespond(withSuccess(
                "{\"object\":\"list\",\"data\":[{\"object\":\"embedding\",\"embedding\":[0.1,0.2],\"index\":0}],"
                        + "\"model\":\"voyage-4\",\"usage\":{\"total_tokens\":3}}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> voyage.embedQuery("x")).isInstanceOf(AiCallException.class).hasMessageContaining("維度");
    }

    /** 依官方格式產生 n 筆 3 維向量的回應（index 倒序，驗證會依 index 排回）。 */
    private static String response(int n) {
        StringBuilder data = new StringBuilder();
        for (int i = n - 1; i >= 0; i--) {
            if (data.length() > 0) {
                data.append(',');
            }
            data.append("{\"object\":\"embedding\",\"embedding\":[0.1,0.2,").append(i).append("],\"index\":").append(i).append('}');
        }
        return "{\"object\":\"list\",\"data\":[" + data + "],\"model\":\"voyage-4\",\"usage\":{\"total_tokens\":8}}";
    }
}
