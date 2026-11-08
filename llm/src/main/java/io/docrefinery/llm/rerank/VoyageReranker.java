package io.docrefinery.llm.rerank;

import io.docrefinery.llm.audit.AiCallException;
import io.docrefinery.llm.audit.AiCallRecorder;
import io.docrefinery.llm.audit.AuditSettings;
import io.docrefinery.llm.audit.CallAuditor;
import io.docrefinery.llm.audit.Masker;
import io.docrefinery.llm.audit.RetryPolicy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Voyage AI 重排（/v1/rerank）：一次送整批候選，回傳每筆與查詢的相關分數（0～1，依輸入順序）。
 * 文字先遮罩、每批寫一筆稽核紀錄；暫時性錯誤依重試政策重試。模型由 .env 的 RERANK_MODEL 設定。
 */
public class VoyageReranker {

    private static final String PATH = "/v1/rerank";
    /** Voyage 單次重排的文件數上限。 */
    static final int MAX_DOCUMENTS = 1000;

    /**
     * 設定。
     *
     * @param baseUrl API 位址
     * @param apiKey  金鑰（VOYAGE_API_KEY）
     * @param model   重排模型（RERANK_MODEL）
     */
    public record Settings(String baseUrl, String apiKey, String model) {
    }

    private final RestClient restClient;
    private final Settings settings;
    private final Masker masker;
    private final CallAuditor auditor;
    private final Supplier<RetryPolicy> retry;
    private final JsonMapper json = JsonMapper.builder().build();

    public VoyageReranker(RestClient restClient, Settings settings, AiCallRecorder recorder, Masker masker,
            Supplier<AuditSettings> audit, Supplier<RetryPolicy> retry) {
        this.restClient = restClient;
        this.settings = settings;
        this.masker = masker;
        this.retry = retry;
        this.auditor = new CallAuditor(recorder, audit, "voyage");
    }

    /** 模型名稱。 */
    public String model() {
        return settings.model();
    }

    /**
     * 重排：回傳每個候選的相關分數（與輸入順序一致）。候選超過上限時分批。
     *
     * @param correlationId 稽核關聯 ID，可為 null
     */
    public List<Double> scores(String query, List<String> documents, String correlationId) {
        List<Double> out = new ArrayList<>(documents.size());
        for (int i = 0; i < documents.size(); i += MAX_DOCUMENTS) {
            List<String> batch = documents.subList(i, Math.min(documents.size(), i + MAX_DOCUMENTS));
            out.addAll(retry.get().execute(() -> once(query, batch, correlationId)));
        }
        return out;
    }

    private List<Double> once(String query, List<String> batch, String correlationId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", settings.model());
        body.put("query", masker.mask(query));
        body.put("documents", batch.stream().map(masker::mask).toList());
        body.put("truncation", true);
        String requestJson = json.writeValueAsString(body);
        Instant start = Instant.now();
        try {
            String response = restClient.post().uri(settings.baseUrl() + PATH)
                    .header("Authorization", "Bearer " + settings.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestJson)
                    .retrieve()
                    .body(String.class);
            JsonNode root = json.readTree(response);
            Double[] scores = new Double[batch.size()];
            for (JsonNode item : root.path("data")) {
                scores[item.path("index").asInt()] = item.path("relevance_score").asDouble();
            }
            if (Arrays.stream(scores).anyMatch(s -> s == null)) {
                throw new AiCallException("Voyage 重排回傳筆數不足");
            }
            JsonNode tokens = root.path("usage").path("total_tokens");
            auditor.record(settings.model(), "rerank", correlationId, requestJson, null,
                    tokens.isNumber() ? tokens.asInt() : null, null, null, null, start);
            return Arrays.asList(scores);
        } catch (HttpClientErrorException.TooManyRequests | HttpServerErrorException | ResourceAccessException e) {
            auditor.record(settings.model(), "rerank", correlationId, requestJson, null, null, null, null,
                    e.getMessage(), start);
            throw new AiCallException("Voyage 重排失敗：" + e.getMessage(), e, true);
        } catch (RuntimeException e) {
            auditor.record(settings.model(), "rerank", correlationId, requestJson, null, null, null, null,
                    e.getMessage(), start);
            throw e instanceof AiCallException a ? a : new AiCallException("Voyage 重排失敗：" + e.getMessage(), e);
        }
    }
}
