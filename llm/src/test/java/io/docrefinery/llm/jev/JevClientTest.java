package io.docrefinery.llm.jev;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withTooManyRequests;

import io.docrefinery.llm.audit.AiCallException;
import io.docrefinery.llm.audit.AiCallRecord;
import io.docrefinery.llm.audit.AuditSettings;
import io.docrefinery.llm.audit.Maskers;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Jev（TypeSafe System One）用戶端：請求格式、回應解析（真實錄製）、遮罩、稽核、重試。
 */
class JevClientTest {

    private MockRestServiceServer server;
    private JevClient jev;
    private final List<AiCallRecord> records = java.util.Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://jev");
        server = MockRestServiceServer.bindTo(builder).build();
        jev = new JevClient(builder.build(), new JevSettings("https://jev", "k", "jev-1.14.0", 4),
                records::add, Maskers.taiwanNationalId(), new AuditSettings("default", false), new io.docrefinery.llm.audit.RetryPolicy(3, java.time.Duration.ZERO, d -> { }));
    }

    @Test
    void asksChoiceAndNoulAndParsesRealResponse() throws IOException {
        server.expect(requestTo("https://jev/v1/systemone")).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer k"))
                .andExpect(jsonPath("$.model").value("jev-1.14.0"))
                .andExpect(jsonPath("$.questions.topic.type").value("choice"))
                .andExpect(jsonPath("$.questions.topic.criteria.交通").value("道路、捷運"))
                .andExpect(jsonPath("$.questions.has_numbers.type").value("noul"))
                .andExpect(jsonPath("$.questions.has_numbers.criteria.true").value("有數字"))
                .andExpect(jsonPath("$.state.chunk").value("聯絡人 [身分證字號] 長照據點 412 處"))
                .andRespond(withSuccess(fixture(), MediaType.APPLICATION_JSON));
        Map<String, JevQuestion> questions = new LinkedHashMap<>();
        questions.put("topic", new JevQuestion.Choice("主要議題？", criteria("長期照顧", "長照", "交通", "道路、捷運")));
        questions.put("has_numbers", new JevQuestion.Noul("是否有數字？", "有數字", "沒有"));

        Map<String, JevAnswer> answers = jev.ask("classify-topic", Map.of("chunk", "聯絡人 A123456789 長照據點 412 處"),
                questions, "doc-1");

        JevAnswer.Choice topic = (JevAnswer.Choice) answers.get("topic");
        assertThat(topic.choice()).isEqualTo("長期照顧");
        assertThat(topic.confidence()).isEqualTo(1.0);
        assertThat(topic.probabilities()).containsEntry("交通", 0.0);
        assertThat(((JevAnswer.Noul) answers.get("has_numbers")).probability()).isEqualTo(0.99);
        AiCallRecord r = records.getFirst();
        assertThat(r.provider()).isEqualTo("typesafe");
        assertThat(r.model()).isEqualTo("jev-1.14.0");
        assertThat(r.purpose()).isEqualTo("classify-topic");
        assertThat(r.promptTokens()).isEqualTo(521);
        assertThat(r.status()).isEqualTo(AiCallRecord.Status.SUCCESS);
    }

    /** 429／5xx 可重試。 */
    @Test
    void retriesOnceOnRateLimit() throws IOException {
        server.expect(requestTo("https://jev/v1/systemone")).andRespond(withTooManyRequests());
        server.expect(requestTo("https://jev/v1/systemone")).andRespond(withSuccess(fixture(), MediaType.APPLICATION_JSON));

        assertThat(jev.ask("p", Map.of("chunk", "x"), Map.of("has_numbers", new JevQuestion.Noul("?", null, null)), null))
                .containsKey("has_numbers");
    }

    /** 最多重試 3 次（共 4 次請求），每次都寫稽核紀錄。 */
    @Test
    void failsAfterRetriesExhausted() {
        server.expect(times(4), requestTo("https://jev/v1/systemone")).andRespond(withServerError());

        assertThatThrownBy(() -> jev.ask("p", Map.of("chunk", "x"),
                Map.of("q", new JevQuestion.Noul("?", null, null)), null))
                .isInstanceOf(AiCallException.class);
        assertThat(records).hasSize(4).allSatisfy(r -> assertThat(r.status()).isEqualTo(AiCallRecord.Status.FAILED));
    }

    /** 401 不重試。 */
    @Test
    void doesNotRetryUnauthorized() {
        server.expect(times(1), requestTo("https://jev/v1/systemone"))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators
                        .withStatus(org.springframework.http.HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> jev.ask("p", Map.of("chunk", "x"),
                Map.of("q", new JevQuestion.Noul("?", null, null)), null))
                .isInstanceOfSatisfying(AiCallException.class, e -> assertThat(e.retryable()).isFalse());
        server.verify();
    }

    /** 重排：每組（查詢, 候選）一個 Noul 請求，平行送，依候選順序回傳機率。 */
    @Test
    void relevanceAsksOneNoulPerCandidate() {
        server.expect(times(3), requestTo("https://jev/v1/systemone"))
                .andRespond(withSuccess("{\"model\":\"jev-1.14.0\",\"answers\":{\"relevant\":{\"type\":\"noul\",\"noul\":0.7}},"
                        + "\"usage\":{\"input_tokens\":10,\"output_tokens\":1}}", MediaType.APPLICATION_JSON));

        List<Double> scores = jev.relevance("北北基桃交通", List.of("甲", "乙", "丙"), "q-1");

        assertThat(scores).containsExactly(0.7, 0.7, 0.7);
        assertThat(records).hasSize(3);
    }

    private static Map<String, String> criteria(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static String fixture() throws IOException {
        try (var in = JevClientTest.class.getResourceAsStream("/fixtures/jev-choice-noul.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
