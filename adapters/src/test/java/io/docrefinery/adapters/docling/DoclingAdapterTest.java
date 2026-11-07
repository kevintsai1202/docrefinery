package io.docrefinery.adapters.docling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import io.docrefinery.adapters.TestResources;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.parse.ParseOptions;
import io.docrefinery.core.parse.ParseSource;
import io.docrefinery.core.parse.ParserException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.web.client.RestClient;

/**
 * DoclingAdapter 的 HTTP 互動測試：請求格式、引擎版本取得、錯誤處理。
 */
class DoclingAdapterTest {

    private static final String VERSION_JSON = """
            {"docling-serve":"1.38.2","docling":"2.142.1"}""";

    private MockRestServiceServer server;
    private DoclingAdapter adapter;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://docling");
        server = MockRestServiceServer.bindTo(builder).build();
        adapter = new DoclingAdapter(builder.build(), DoclingSettings.defaults("http://docling"));
    }

    /** 以 multipart 上傳，要求 JSON 輸出、內嵌圖片，並帶入頁範圍。 */
    @Test
    void postsMultipartWithJsonOutputAndPageRange() {
        server.expect(requestTo("http://docling/version")).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(VERSION_JSON, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://docling/v1/convert/file"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(formField("to_formats", "json"))
                .andExpect(formField("image_export_mode", "embedded"))
                .andExpect(formField("table_mode", "accurate"))
                .andExpect(formField("do_ocr", "true"))
                .andExpect(formField("do_picture_classification", "true"))
                .andExpect(formField("page_range", "16", "16"))
                .andExpect(formField("files", "%PDF"))
                .andRespond(withSuccess(TestResources.text("docling/convert-response-p16.json"),
                        MediaType.APPLICATION_JSON));

        UnifiedDoc doc = adapter.parse(new ParseSource("report.pdf", "%PDF".getBytes(StandardCharsets.US_ASCII)),
                ParseOptions.pages(16, 16));

        server.verify();
        assertThat(doc.sourceName()).isEqualTo("report.pdf");
        assertThat(doc.sourceSha256()).hasSize(64);
        assertThat(doc.engine().name()).isEqualTo("docling-serve");
        assertThat(doc.engine().version()).isEqualTo("1.38.2");
        assertThat(doc.tables()).hasSize(1);
    }

    /** 引擎版本只查一次；查不到時不影響解析，版本記為 null。 */
    @Test
    void toleratesMissingVersionEndpoint() {
        server.expect(requestTo("http://docling/version")).andRespond(withServerError());
        server.expect(requestTo("http://docling/v1/convert/file"))
                .andRespond(withSuccess(TestResources.text("docling/convert-response-p16.json"),
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://docling/v1/convert/file"))
                .andRespond(withSuccess(TestResources.text("docling/convert-response-p16.json"),
                        MediaType.APPLICATION_JSON));

        ParseSource source = new ParseSource("a.pdf", new byte[]{1});
        UnifiedDoc first = adapter.parse(source, ParseOptions.DEFAULT);
        adapter.parse(source, ParseOptions.DEFAULT);

        server.verify();
        assertThat(first.engine().version()).isNull();
    }

    /** 引擎回報 failure 時丟出 ParserException，訊息帶引擎的錯誤內容。 */
    @Test
    void failureStatusRaisesParserException() {
        server.expect(requestTo("http://docling/version"))
                .andRespond(withSuccess(VERSION_JSON, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://docling/v1/convert/file"))
                .andRespond(withSuccess("""
                        {"document":{"json_content":null},"status":"failure",
                         "errors":[{"error_message":"PDF 已損毀"}],"processing_time":0.1}""",
                        MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.parse(new ParseSource("a.pdf", new byte[]{1}), ParseOptions.DEFAULT))
                .isInstanceOf(ParserException.class)
                .hasMessageContaining("failure")
                .hasMessageContaining("PDF 已損毀");
    }

    /** partial_success：保留已解析內容，並把 errors 存成文件的 issues，供溯源。 */
    @Test
    void partialSuccessKeepsContentAndRecordsIssues() {
        server.expect(requestTo("http://docling/version"))
                .andRespond(withSuccess(VERSION_JSON, MediaType.APPLICATION_JSON));
        String partial = TestResources.text("docling/convert-response-p16.json")
                .replace("\"status\": \"success\"", "\"status\": \"partial_success\"")
                .replace("\"status\":\"success\"", "\"status\":\"partial_success\"")
                .replace("\"errors\": []", "\"errors\": [{\"component_type\":\"pipeline\",\"module_name\":\"table_structure\",\"error_message\":\"第 3 頁表格逾時\",\"page_no\":3}]")
                .replace("\"errors\":[]", "\"errors\":[{\"component_type\":\"pipeline\",\"module_name\":\"table_structure\",\"error_message\":\"第 3 頁表格逾時\",\"page_no\":3}]");
        assertThat(partial).contains("partial_success").contains("第 3 頁表格逾時");
        server.expect(requestTo("http://docling/v1/convert/file"))
                .andRespond(withSuccess(partial, MediaType.APPLICATION_JSON));

        UnifiedDoc doc = adapter.parse(new ParseSource("a.pdf", new byte[]{1}), ParseOptions.DEFAULT);

        assertThat(doc.tables()).hasSize(1);
        assertThat(doc.issues()).singleElement().satisfies(i -> {
            assertThat(i.component()).isEqualTo("pipeline/table_structure");
            assertThat(i.message()).isEqualTo("第 3 頁表格逾時");
            assertThat(i.pageNo()).isEqualTo(3);
        });
    }

    /** 完全成功時沒有 issues。 */
    @Test
    void successHasNoIssues() {
        server.expect(requestTo("http://docling/version"))
                .andRespond(withSuccess(VERSION_JSON, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://docling/v1/convert/file"))
                .andRespond(withSuccess(TestResources.text("docling/convert-response-p16.json"),
                        MediaType.APPLICATION_JSON));

        assertThat(adapter.parse(new ParseSource("a.pdf", new byte[]{1}), ParseOptions.DEFAULT).issues()).isEmpty();
    }

    @Test
    void httpErrorRaisesParserException() {
        server.expect(requestTo("http://docling/version"))
                .andRespond(withSuccess(VERSION_JSON, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://docling/v1/convert/file")).andRespond(withServerError());

        assertThatThrownBy(() -> adapter.parse(new ParseSource("a.pdf", new byte[]{1}), ParseOptions.DEFAULT))
                .isInstanceOf(ParserException.class)
                .extracting(e -> ((ParserException) e).engine()).isEqualTo("docling-serve");
    }

    @Test
    void settingsDefaultsAllowLongCpuConversions() {
        DoclingSettings s = DoclingSettings.defaults("http://x");

        assertThat(s.readTimeout()).isGreaterThanOrEqualTo(Duration.ofMinutes(10));
        assertThat(s.tableMode()).isEqualTo("accurate");
    }

    /**
     * 比對 multipart 表單中某欄位的所有值（依出現順序）。
     * 直接解析請求內容，免去為了測試引入 servlet 的 multipart 解析器。
     */
    private static RequestMatcher formField(String name, String... expected) {
        return request -> {
            String body = ((MockClientHttpRequest) request).getBodyAsString(StandardCharsets.UTF_8);
            // 每個 part：Content-Disposition 行含 name="xxx"，其後若干標頭行、空行、值
            Matcher m = Pattern.compile("name=\"" + Pattern.quote(name)
                    + "\"[^\r\n]*\r\n(?:[^\r\n]+\r\n)*\r\n([^\r\n]*)").matcher(body);
            List<String> values = new ArrayList<>();
            while (m.find()) {
                values.add(m.group(1));
            }
            assertThat(values).as("表單欄位 %s", name).containsExactly(expected);
        };
    }
}
