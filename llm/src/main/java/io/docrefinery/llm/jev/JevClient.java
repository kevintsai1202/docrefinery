package io.docrefinery.llm.jev;

import io.docrefinery.llm.audit.AiCallException;
import io.docrefinery.llm.audit.AiCallRecord;
import io.docrefinery.llm.audit.AiCallRecorder;
import io.docrefinery.llm.audit.AuditSettings;
import io.docrefinery.llm.audit.CallAuditor;
import io.docrefinery.llm.audit.Masker;
import io.docrefinery.llm.audit.RetryPolicy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Jev 用戶端：送 state + questions，回傳型別化的答案。用於分類、篩選與重排。
 * state 內的字串一律先遮罩；每次 HTTP 呼叫寫一筆稽核紀錄；429／5xx／連線錯誤依 {@link RetryPolicy} 重試。
 */
public class JevClient {

    private static final String PATH = "/v1/systemone";

    private final RestClient restClient;
    private final JevSettings settings;
    private final Masker masker;
    private final CallAuditor auditor;
    private final JsonMapper json = JsonMapper.builder().build();
    /** 限制同時送出的請求數，避免重排大量候選時撞到限速。 */
    private final Semaphore permits;
    /** 重試政策（429、5xx、連線錯誤）。 */
    private final java.util.function.Supplier<RetryPolicy> retry;

    public JevClient(RestClient restClient, JevSettings settings, AiCallRecorder recorder, Masker masker,
            AuditSettings audit, RetryPolicy retry) {
        this(restClient, settings, recorder, masker, () -> audit, () -> retry);
    }

    /** 稽核設定與重試政策每次呼叫時讀取（可在設定頁即時調整）。 */
    public JevClient(RestClient restClient, JevSettings settings, AiCallRecorder recorder, Masker masker,
            java.util.function.Supplier<AuditSettings> audit, java.util.function.Supplier<RetryPolicy> retry) {
        this.retry = retry;
        this.restClient = restClient;
        this.settings = settings;
        this.masker = masker;
        this.auditor = new CallAuditor(recorder, audit, "typesafe");
        this.permits = new Semaphore(Math.max(1, settings.maxConcurrency()));
    }

    /**
     * 問一組問題（同一份 state，平行判斷，彼此看不到答案）。
     *
     * @param purpose       用途，寫入稽核紀錄
     * @param state         判斷所需的資料；字串值會先遮罩
     * @param questions     問題 ID → 問題
     * @param correlationId 關聯 ID，可為 null
     * @return 問題 ID → 答案
     */
    public Map<String, JevAnswer> ask(String purpose, Map<String, ?> state, Map<String, JevQuestion> questions,
            String correlationId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", settings.model());
        body.put("state", maskValue(state));
        Map<String, Object> q = new LinkedHashMap<>();
        questions.forEach((id, question) -> q.put(id, question.toRequest()));
        body.put("questions", q);
        String requestJson = json.writeValueAsString(body);

        permits.acquireUninterruptibly();
        try {
            return retry.get().execute(() -> send(purpose, correlationId, requestJson, requestJson, false));
        } finally {
            permits.release();
        }
    }

    /**
     * 帶圖片問（Jev 1.13 起支援 PNG／JPEG；需 TypeSafe-Danger-Zone-Images 標頭）。圖片會出境，只用在使用者核可的地方
     * （2026-11-08：摘要前的圖片篩選，只看文字判斷不確定時才送）。圖片在 state 以參照字串出現，稽核紀錄只記圖片的 SHA-256。
     *
     * @param images 參照字串 → PNG 位元組（參照字串須是全請求唯一的，例如 UUID）
     */
    public Map<String, JevAnswer> askWithImages(String purpose, Map<String, ?> state, Map<String, byte[]> images,
            Map<String, JevQuestion> questions, String correlationId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", settings.model());
        body.put("state", maskValue(state));
        Map<String, Object> q = new LinkedHashMap<>();
        questions.forEach((id, question) -> q.put(id, question.toRequest()));
        body.put("questions", q);
        Map<String, Object> assets = new LinkedHashMap<>();
        Map<String, Object> auditAssets = new LinkedHashMap<>();
        images.forEach((ref, png) -> {
            assets.put(ref, Map.of("type", "image", "format", "png",
                    "data_base64", java.util.Base64.getEncoder().encodeToString(png)));
            auditAssets.put(ref, Map.of("type", "image", "format", "png", "sha256", AiCallRecord.sha256Bytes(png),
                    "bytes", png.length));
        });
        body.put("assets", assets);
        String requestJson = json.writeValueAsString(body);
        body.put("assets", auditAssets);
        String auditJson = json.writeValueAsString(body);

        permits.acquireUninterruptibly();
        try {
            return retry.get().execute(() -> send(purpose, correlationId, requestJson, auditJson, true));
        } finally {
            permits.release();
        }
    }

    /**
     * 重排：每個候選問一次「是否與查詢相關」的 Noul，平行送出，依候選順序回傳機率。
     */
    public List<Double> relevance(String query, List<String> candidates, String correlationId) {
        JevQuestion question = new JevQuestion.Noul(
                "`passage` 是否包含能回答或直接支持 `query` 的資訊？",
                "段落直接回答或提供查詢所需的事實、數據",
                "段落與查詢無關，或只是提到相同關鍵字");
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Double>> futures = new ArrayList<>();
            for (String candidate : candidates) {
                futures.add(pool.submit(() -> {
                    Map<String, JevAnswer> a = ask("rerank", Map.of("query", query, "passage", candidate),
                            Map.of("relevant", question), correlationId);
                    return ((JevAnswer.Noul) a.get("relevant")).probability();
                }));
            }
            List<Double> scores = new ArrayList<>();
            for (Future<Double> f : futures) {
                scores.add(f.get());
            }
            return scores;
        } catch (ExecutionException e) {
            throw e.getCause() instanceof AiCallException a ? a : new AiCallException("Jev 重排失敗", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiCallException("Jev 重排被中斷", e);
        }
    }

    /** 送出一次請求並寫稽核紀錄；暫時性錯誤標為可重試。 */
    private Map<String, JevAnswer> send(String purpose, String correlationId, String requestJson, String auditJson,
            boolean images) {
        {
            Instant start = Instant.now();
            try {
                String response = restClient.post().uri(settings.baseUrl() + PATH)
                        .header("Authorization", "Bearer " + settings.apiKey())
                        .headers(h -> {
                            if (images) {
                                h.set("TypeSafe-Danger-Zone-Images", "true");
                            }
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(requestJson)
                        .retrieve()
                        .body(String.class);
                JsonNode root = json.readTree(response);
                JsonNode usage = root.path("usage");
                auditor.record(root.path("model").asString(settings.model()), purpose, correlationId, auditJson,
                        root.path("answers").toString(), intOrNull(usage.path("input_tokens")),
                        intOrNull(usage.path("output_tokens")), null, null, start);
                return parseAnswers(root.path("answers"));
            } catch (HttpClientErrorException.TooManyRequests | HttpServerErrorException | ResourceAccessException e) {
                auditor.record(settings.model(), purpose, correlationId, auditJson, null, null, null, null,
                        e.getMessage(), start);
                throw new AiCallException("Jev 呼叫失敗：" + e.getMessage(), e, true);
            } catch (RuntimeException e) {
                auditor.record(settings.model(), purpose, correlationId, auditJson, null, null, null, null,
                        e.getMessage(), start);
                throw new AiCallException("Jev 呼叫失敗：" + e.getMessage(), e);
            }
        }
    }

    /** 解析 answers 物件；未知型別略過。 */
    private static Map<String, JevAnswer> parseAnswers(JsonNode answers) {
        Map<String, JevAnswer> result = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> e : answers.properties()) {
            JsonNode a = e.getValue();
            switch (a.path("type").asString("")) {
                case "choice" -> {
                    Map<String, Double> probs = new LinkedHashMap<>();
                    for (Map.Entry<String, JsonNode> p : a.path("probabilities").properties()) {
                        probs.put(p.getKey(), p.getValue().asDouble());
                    }
                    result.put(e.getKey(), new JevAnswer.Choice(a.path("choice").asString(),
                            a.path("confidence").asDouble(), probs));
                }
                case "noul" -> result.put(e.getKey(), new JevAnswer.Noul(a.path("noul").asDouble()));
                default -> {
                    // score、box 等型別目前未使用
                }
            }
        }
        return result;
    }

    /** 遞迴遮罩 state 中的字串值。 */
    private Object maskValue(Object value) {
        if (value instanceof String s) {
            return masker.mask(s);
        }
        if (value instanceof Map<?, ?> m) {
            Map<Object, Object> out = new LinkedHashMap<>();
            m.forEach((k, v) -> out.put(k, maskValue(v)));
            return out;
        }
        if (value instanceof List<?> l) {
            return l.stream().map(this::maskValue).toList();
        }
        return value;
    }

    private static Integer intOrNull(JsonNode n) {
        return n.isNumber() ? n.asInt() : null;
    }
}
