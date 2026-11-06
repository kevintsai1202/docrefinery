package io.docrefinery.adapters.mineru;

import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.parse.ParseOptions;
import io.docrefinery.core.parse.ParseSource;
import io.docrefinery.core.parse.ParserAdapter;
import io.docrefinery.core.parse.ParserException;
import java.net.http.HttpClient;
import java.time.Instant;
import java.util.Set;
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
 * MinerU 4.0 V1 API 的解析適配器：送出非同步任務 → 輪詢狀態 → 取回結果 → 解析 content_list。
 *
 * <p><b>未對真實服務驗證。</b>本機無 NVIDIA GPU，無法啟動 MinerU。請求路徑依官方文件
 * （{@code POST /v1/tasks}、{@code status_url}、{@code result_url}），但狀態值與結果 JSON 的欄位
 * （{@code files[].name}、{@code files[].content}）是依文件敘述推定。有 GPU 主機後，
 * 須錄製真實回應補測試，並視情況修正 {@link #isSuccess}、{@link #findContentList}。
 * 真正的轉換邏輯在 {@link MinerUContentListMapper}，不受此不確定性影響。
 */
public class MinerUAdapter implements ParserAdapter {

    /** 引擎名稱。 */
    public static final String ENGINE = "mineru";

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    /** 推定的成功狀態值（含部分成功）。 */
    private static final Set<String> SUCCESS = Set.of("succeeded", "success", "completed", "done", "partial");
    /** 推定的失敗狀態值。 */
    private static final Set<String> FAILURE = Set.of("failed", "failure", "error", "cancelled", "canceled");

    private final RestClient client;
    private final MinerUSettings settings;

    public MinerUAdapter(RestClient client, MinerUSettings settings) {
        this.client = client;
        this.settings = settings;
    }

    /** 依設定建立帶逾時的 RestClient 與適配器。 */
    public static MinerUAdapter create(MinerUSettings settings) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build());
        factory.setReadTimeout(settings.readTimeout());
        return new MinerUAdapter(
                RestClient.builder().baseUrl(settings.baseUrl()).requestFactory(factory).build(), settings);
    }

    @Override
    public String engineName() {
        return ENGINE;
    }

    @Override
    public UnifiedDoc parse(ParseSource source, ParseOptions options) {
        if (options.hasPageRange()) {
            // MinerU 4.0 的頁範圍參數名稱尚未確認，明確拒絕，避免默默解析整份文件。
            // 依 ParserAdapter 契約丟 ParserException，而非 UnsupportedOperationException。
            throw new ParserException(ENGINE, "尚未支援頁範圍（MinerU 4.0 參數名稱未確認）");
        }
        JsonNode task = submit(source);
        String statusUrl = required(task, "status_url");
        String resultUrl = required(task, "result_url");

        waitUntilDone(statusUrl);
        JsonNode result = getJson(resultUrl);
        JsonNode contentList = findContentList(result);
        return MinerUContentListMapper.map(contentList, source.fileName(), source.sha256(),
                new EngineInfo(ENGINE, result.path("version").asString(null)));
    }

    /** 送出解析任務，回傳含 task_id / status_url / result_url 的 JSON。 */
    private JsonNode submit(ParseSource source) {
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("files", new ByteArrayResource(source.content()) {
            @Override
            public String getFilename() {
                return source.fileName();
            }
        });
        try {
            return readJson(client.post().uri("/v1/tasks")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(form)
                    .retrieve()
                    .body(String.class));
        } catch (RestClientException e) {
            throw new ParserException(ENGINE, "送出任務失敗：" + e.getMessage(), e);
        }
    }

    /** 輪詢任務狀態直到成功；失敗或超過 maxWait 時丟出 ParserException。 */
    private void waitUntilDone(String statusUrl) {
        Instant deadline = Instant.now().plus(settings.maxWait());
        while (true) {
            JsonNode status = getJson(statusUrl);
            String state = status.path("status").asString("").toLowerCase();
            if (isSuccess(state)) {
                return;
            }
            if (FAILURE.contains(state)) {
                throw new ParserException(ENGINE, "任務狀態為 " + state + "：" + status.path("error"));
            }
            if (Instant.now().isAfter(deadline)) {
                throw new ParserException(ENGINE, "等待逾時（" + settings.maxWait() + "），最後狀態：" + state);
            }
            sleep();
        }
    }

    private static boolean isSuccess(String state) {
        return SUCCESS.contains(state);
    }

    /**
     * 從結果 JSON 找出 content_list。推定格式：{@code files[]} 每個元素有 {@code name} 與 {@code content}，
     * content 可能是 JSON 字串或已展開的陣列。
     */
    private static JsonNode findContentList(JsonNode result) {
        for (JsonNode file : result.path("files")) {
            String name = file.path("name").asString(file.path("path").asString(""));
            if (name.endsWith("content_list.json")) {
                JsonNode content = file.path("content");
                JsonNode list = content.isString() ? readJson(content.asString()) : content;
                if (list.isArray()) {
                    return list;
                }
            }
        }
        throw new ParserException(ENGINE, "結果中找不到 content_list.json");
    }

    private JsonNode getJson(String url) {
        try {
            return readJson(client.get().uri(url).retrieve().body(String.class));
        } catch (RestClientException e) {
            throw new ParserException(ENGINE, "GET " + url + " 失敗：" + e.getMessage(), e);
        }
    }

    private void sleep() {
        try {
            Thread.sleep(settings.pollInterval());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ParserException(ENGINE, "輪詢被中斷", e);
        }
    }

    private static String required(JsonNode node, String field) {
        String value = node.path(field).asString("");
        if (value.isEmpty()) {
            throw new ParserException(ENGINE, "回應缺少 " + field + "：" + node);
        }
        return value;
    }

    private static JsonNode readJson(String body) {
        try {
            return MAPPER.readTree(body == null ? "" : body);
        } catch (JacksonException e) {
            throw new ParserException(ENGINE, "回應不是合法 JSON：" + e.getOriginalMessage(), e);
        }
    }
}
