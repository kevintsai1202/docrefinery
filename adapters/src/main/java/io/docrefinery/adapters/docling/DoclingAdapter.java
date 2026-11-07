package io.docrefinery.adapters.docling;

import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.ParseIssue;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.parse.ParseOptions;
import io.docrefinery.core.parse.ParseSource;
import io.docrefinery.core.parse.ParserAdapter;
import io.docrefinery.core.parse.ParserException;
import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.List;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * docling-serve 的解析適配器。
 *
 * <p>呼叫同步端點 {@code POST /v1/convert/file}，要求 JSON（DoclingDocument）輸出、圖片內嵌，
 * 再交給 {@link DoclingDocumentMapper} 轉成 UnifiedDoc。引擎版本從 {@code GET /version} 取得一次後快取。
 */
public class DoclingAdapter implements ParserAdapter {

    /** 引擎名稱。 */
    public static final String ENGINE = "docling-serve";

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final RestClient client;
    private final DoclingSettings settings;
    /** 快取的引擎資訊；第一次解析時才查詢，查詢失敗也會快取（版本為 null），避免每次重試。 */
    private volatile EngineInfo engineInfo;

    /**
     * @param client   已設定 baseUrl 的 RestClient
     * @param settings 轉換設定
     */
    public DoclingAdapter(RestClient client, DoclingSettings settings) {
        this.client = client;
        this.settings = settings;
    }

    /** 依設定建立帶逾時的 RestClient 與適配器。 */
    public static DoclingAdapter create(DoclingSettings settings) {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(settings.connectTimeout())
                // docling-serve 以 uvicorn 提供 HTTP/1.1，固定版本避免 h2c 升級協商
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(settings.readTimeout());
        RestClient client = RestClient.builder().baseUrl(settings.baseUrl()).requestFactory(factory).build();
        return new DoclingAdapter(client, settings);
    }

    @Override
    public String engineName() {
        return ENGINE;
    }

    @Override
    public UnifiedDoc parse(ParseSource source, ParseOptions options) {
        EngineInfo engine = engine();
        String body;
        try {
            body = client.post()
                    .uri("/v1/convert/file")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(form(source, options))
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException e) {
            throw new ParserException(ENGINE, "呼叫 /v1/convert/file 失敗：" + e.getMessage(), e);
        }

        JsonNode response = readJson(body);
        String status = response.path("status").asString("");
        // partial_success 代表部分頁面失敗，仍回傳已解析的內容；失敗細節存入 UnifiedDoc.issues
        if (!"success".equals(status) && !"partial_success".equals(status)) {
            throw new ParserException(ENGINE, "轉換狀態為 " + status + "，errors=" + response.path("errors"));
        }
        JsonNode content = response.path("document").path("json_content");
        if (!content.isObject()) {
            throw new ParserException(ENGINE, "回應缺少 document.json_content");
        }
        return DoclingDocumentMapper.map(content, source.fileName(), source.sha256(), engine)
                .withIssues(issuesOf(response.path("errors")));
    }

    /**
     * 把 docling-serve 的 errors[]（ErrorItem：component_type、module_name、error_message、page_no）轉成 ParseIssue。
     * 欄位名稱已對照 docling-serve 1.38.2 的 /openapi.json。
     * 欄位缺漏時以整個節點文字當訊息，確保問題不被吞掉。
     */
    private static List<ParseIssue> issuesOf(JsonNode errors) {
        List<ParseIssue> issues = new ArrayList<>();
        for (JsonNode e : errors) {
            String type = e.path("component_type").asString("");
            String module = e.path("module_name").asString("");
            String component = type.isEmpty() && module.isEmpty() ? null
                    : type.isEmpty() ? module : module.isEmpty() ? type : type + "/" + module;
            String message = e.path("error_message").asString("");
            Integer pageNo = e.path("page_no").isInt() ? e.path("page_no").asInt() : null;
            issues.add(new ParseIssue(component, message.isEmpty() ? e.toString() : message, pageNo));
        }
        return issues;
    }

    /** 組 multipart 表單。檔案欄位需帶檔名，docling-serve 以副檔名判斷格式。 */
    private MultiValueMap<String, Object> form(ParseSource source, ParseOptions options) {
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("files", new ByteArrayResource(source.content()) {
            @Override
            public String getFilename() {
                return source.fileName();
            }
        });
        form.add("to_formats", "json");
        form.add("image_export_mode", "embedded");
        form.add("table_mode", settings.tableMode());
        form.add("do_ocr", String.valueOf(options.ocr()));
        // 本地圖片分類（工程圖、折線圖、長條圖、照片…），決定圖說與後續處理；實測每頁多幾秒
        form.add("do_picture_classification", "true");
        form.add("document_timeout", String.valueOf(settings.documentTimeout().toSeconds()));
        if (options.hasPageRange()) {
            // page_range 為 (起, 迄) 兩個值，表單中重複同一欄位傳遞
            form.add("page_range", String.valueOf(options.firstPage() == null ? 1 : options.firstPage()));
            form.add("page_range", String.valueOf(options.lastPage() == null ? Integer.MAX_VALUE : options.lastPage()));
        }
        return form;
    }

    /** 取得（並快取）引擎版本；查詢失敗不影響解析。 */
    private EngineInfo engine() {
        EngineInfo cached = engineInfo;
        if (cached != null) {
            return cached;
        }
        String version = null;
        try {
            String body = client.get().uri("/version").retrieve().body(String.class);
            version = readJson(body).path(ENGINE).asString(null);
        } catch (RestClientException | ParserException e) {
            // 舊版 docling-serve 沒有 /version，版本記為 null 即可
        }
        EngineInfo info = new EngineInfo(ENGINE, version);
        engineInfo = info;
        return info;
    }

    private static JsonNode readJson(String body) {
        try {
            return MAPPER.readTree(body == null ? "" : body);
        } catch (JacksonException e) {
            throw new ParserException(ENGINE, "回應不是合法 JSON：" + e.getOriginalMessage(), e);
        }
    }
}
