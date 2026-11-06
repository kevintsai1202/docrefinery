package io.docrefinery.adapters.mineru;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import io.docrefinery.adapters.TestResources;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.parse.ParseOptions;
import io.docrefinery.core.parse.ParseSource;
import io.docrefinery.core.parse.ParserException;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * MinerUAdapter 的 HTTP 流程測試。
 *
 * <p>注意：MinerU 4.0 V1 API 的回應格式只依官方文件推定，尚未對真實服務驗證（本機無 GPU）。
 * 這裡驗證的是「送出 → 輪詢 → 取結果 → 交給 mapper」的流程與請求形狀，不保證與真實服務相容。
 */
class MinerUAdapterTest {

    private MockRestServiceServer server;
    private MinerUAdapter adapter;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://mineru");
        server = MockRestServiceServer.bindTo(builder).build();
        adapter = new MinerUAdapter(builder.build(),
                new MinerUSettings("http://mineru", Duration.ofMinutes(1), Duration.ZERO, Duration.ofSeconds(5)));
    }

    @Test
    void submitsTaskPollsAndReadsContentList() {
        server.expect(requestTo("http://mineru/v1/tasks")).andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON).body("""
                        {"task_id":"t1","status_url":"/v1/tasks/t1","result_url":"/v1/tasks/t1/result"}"""));
        server.expect(requestTo("http://mineru/v1/tasks/t1")).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"status\":\"running\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://mineru/v1/tasks/t1")).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"status\":\"succeeded\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://mineru/v1/tasks/t1/result")).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(resultEnvelope(), MediaType.APPLICATION_JSON));

        UnifiedDoc doc = adapter.parse(new ParseSource("report.pdf", new byte[]{1, 2}), ParseOptions.DEFAULT);

        server.verify();
        assertThat(doc.engine().name()).isEqualTo("mineru");
        assertThat(doc.tables()).hasSize(1);
        assertThat(doc.pageCount()).isEqualTo(3);
    }

    @Test
    void failedTaskRaisesParserException() {
        server.expect(requestTo("http://mineru/v1/tasks"))
                .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON).body("""
                        {"task_id":"t1","status_url":"/v1/tasks/t1","result_url":"/v1/tasks/t1/result"}"""));
        server.expect(requestTo("http://mineru/v1/tasks/t1"))
                .andRespond(withSuccess("{\"status\":\"failed\",\"error\":\"OOM\"}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.parse(new ParseSource("a.pdf", new byte[]{1}), ParseOptions.DEFAULT))
                .isInstanceOf(ParserException.class)
                .hasMessageContaining("failed")
                .hasMessageContaining("OOM");
    }

    /** 頁範圍參數尚未確認 MinerU 4.0 的名稱，明確拒絕，避免默默解析整份文件。 */
    @Test
    void rejectsPageRangeUntilVerified() {
        assertThatThrownBy(() -> adapter.parse(new ParseSource("a.pdf", new byte[]{1}), ParseOptions.pages(1, 2)))
                // 依 ParserAdapter 契約只丟 ParserException，任務流程才能一致地標記失敗
                .isInstanceOf(ParserException.class)
                .hasMessageContaining("頁範圍");
    }

    /** 推定的結果格式：files[] 內嵌各輸出檔內容，content_list 以 JSON 字串存放。 */
    private static String resultEnvelope() {
        String contentList = TestResources.text("mineru/content-list-synthetic.json");
        String escaped = jsonString(contentList);
        return """
                {"status":"succeeded","files":[
                  {"name":"report.md","content":"# 略"},
                  {"name":"report_content_list.json","content":%s}
                ]}""".formatted(escaped);
    }

    /** 把字串編成 JSON 字串字面值。 */
    private static String jsonString(String s) {
        return tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(s);
    }
}
