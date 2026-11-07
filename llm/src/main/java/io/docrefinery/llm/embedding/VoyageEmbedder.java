package io.docrefinery.llm.embedding;

import io.docrefinery.core.embedding.TextEmbedder;
import io.docrefinery.llm.audit.AiCallException;
import io.docrefinery.llm.audit.AiCallRecorder;
import io.docrefinery.llm.audit.AuditSettings;
import io.docrefinery.llm.audit.CallAuditor;
import io.docrefinery.llm.audit.Masker;
import io.docrefinery.llm.audit.RetryPolicy;
import io.docrefinery.llm.chat.AiCallContext;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Voyage AI 向量化（{@link TextEmbedder} 實作）。
 * 建索引用 input_type=document、查詢用 query；明確指定 output_dimension，並檢查回傳維度避免汙染索引。
 * 文字先遮罩、每批寫一筆稽核紀錄。
 */
public class VoyageEmbedder implements TextEmbedder {

    private static final String PATH = "/v1/embeddings";

    private final RestClient restClient;
    private final VoyageSettings settings;
    private final Masker masker;
    private final CallAuditor auditor;
    private final JsonMapper json = JsonMapper.builder().build();
    /** 重試政策（429、5xx、連線錯誤）。 */
    private final java.util.function.Supplier<RetryPolicy> retry;

    public VoyageEmbedder(RestClient restClient, VoyageSettings settings, AiCallRecorder recorder, Masker masker,
            AuditSettings audit, RetryPolicy retry) {
        this(restClient, settings, recorder, masker, () -> audit, () -> retry);
    }

    /** 稽核設定與重試政策每次呼叫時讀取（可在設定頁即時調整）。 */
    public VoyageEmbedder(RestClient restClient, VoyageSettings settings, AiCallRecorder recorder, Masker masker,
            java.util.function.Supplier<AuditSettings> audit, java.util.function.Supplier<RetryPolicy> retry) {
        this.retry = retry;
        this.restClient = restClient;
        this.settings = settings;
        this.masker = masker;
        this.auditor = new CallAuditor(recorder, audit, "voyage");
    }

    @Override
    public String modelId() {
        return "voyage:" + settings.model();
    }

    @Override
    public int dimensions() {
        return settings.dimensions();
    }

    /** 依 batchSize 分批向量化，回傳順序與輸入一致。 */
    @Override
    public List<float[]> embedDocuments(List<String> texts) {
        List<float[]> result = new ArrayList<>(texts.size());
        int size = Math.max(1, settings.batchSize());
        for (int i = 0; i < texts.size(); i += size) {
            result.addAll(embed(texts.subList(i, Math.min(texts.size(), i + size)), "document"));
        }
        return result;
    }

    @Override
    public float[] embedQuery(String query) {
        return embed(List.of(query), "query").getFirst();
    }

    /** 送一批（依重試政策）；回應依 index 排回輸入順序。 */
    private List<float[]> embed(List<String> batch, String inputType) {
        return retry.get().execute(() -> embedOnce(batch, inputType));
    }

    /** 送一次請求並寫稽核紀錄；暫時性錯誤標為可重試。 */
    private List<float[]> embedOnce(List<String> batch, String inputType) {
        List<String> masked = batch.stream().map(masker::mask).toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", settings.model());
        body.put("input", masked);
        body.put("input_type", inputType);
        body.put("output_dimension", settings.dimensions());
        String requestJson = json.writeValueAsString(body);
        String purpose = "embed-" + inputType;
        // TextEmbedder 介面不帶關聯 ID，由呼叫情境提供（例如建索引時的解析結果 id）
        String correlationId = AiCallContext.current().correlationId();
        Instant start = Instant.now();
        try {
            String response = restClient.post().uri(settings.baseUrl() + PATH)
                    .header("Authorization", "Bearer " + settings.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestJson)
                    .retrieve()
                    .body(String.class);
            JsonNode root = json.readTree(response);
            float[][] vectors = new float[batch.size()][];
            for (JsonNode item : root.path("data")) {
                int index = item.path("index").asInt();
                JsonNode emb = item.path("embedding");
                if (emb.size() != settings.dimensions()) {
                    throw new AiCallException("Voyage 回傳維度 " + emb.size() + " 與設定 " + settings.dimensions() + " 不符");
                }
                float[] v = new float[emb.size()];
                for (int d = 0; d < v.length; d++) {
                    v[d] = (float) emb.get(d).asDouble();
                }
                vectors[index] = v;
            }
            for (float[] v : vectors) {
                if (v == null) {
                    throw new AiCallException("Voyage 回傳筆數不足");
                }
            }
            JsonNode tokens = root.path("usage").path("total_tokens");
            // 輸出是向量，稽核只記筆數（outputChars 以批次筆數表示意義不大，傳 null）
            auditor.record(settings.model(), purpose, correlationId, requestJson, null,
                    tokens.isNumber() ? tokens.asInt() : null, null, null, null, start);
            return List.of(vectors);
        } catch (HttpClientErrorException.TooManyRequests | HttpServerErrorException | ResourceAccessException e) {
            auditor.record(settings.model(), purpose, correlationId, requestJson, null, null, null, null, e.getMessage(), start);
            throw new AiCallException("Voyage 呼叫失敗：" + e.getMessage(), e, true);
        } catch (AiCallException e) {
            auditor.record(settings.model(), purpose, correlationId, requestJson, null, null, null, null, e.getMessage(), start);
            throw e;
        } catch (RuntimeException e) {
            auditor.record(settings.model(), purpose, correlationId, requestJson, null, null, null, null, e.getMessage(), start);
            throw new AiCallException("Voyage 呼叫失敗：" + e.getMessage(), e);
        }
    }
}
