package io.docrefinery.pipeline.digest;

import io.docrefinery.storage.ai.AiResultCacheStore;
import java.time.Clock;
import java.util.Locale;
import java.util.Optional;

/**
 * 摘要用 LLM 與 Jev 呼叫的結果快取（省額度）：同樣的模型、用途與完整輸入直接沿用結果。
 * 重建索引、調整設定後重跑、失敗重試時，內容沒變的章節不再呼叫。重寫的 prompt 帶不合格原因，不會命中舊結果。
 */
public final class CachedDigestCalls {

    private CachedDigestCalls() {
    }

    /** 快取查詢與寫入（測試可換成記憶體實作）。 */
    public interface Cache {
        Optional<String> get(String key);

        void put(String key, String kind, String model, String purpose, String result);
    }

    /** 以資料庫快取表實作。 */
    public static Cache of(AiResultCacheStore store, Clock clock) {
        return new Cache() {
            @Override
            public Optional<String> get(String key) {
                return store.get(key, clock.instant());
            }

            @Override
            public void put(String key, String kind, String model, String purpose, String result) {
                store.put(key, kind, model, purpose, result, clock.instant());
            }
        };
    }

    /** 包裝 LLM 呼叫。 */
    public static DocumentDigester.Summarize llm(DocumentDigester.Summarize delegate, Cache cache, String model) {
        return (role, purpose, prompt) -> {
            // 推理強度影響輸出，納入鍵
            String key = AiResultCacheStore.key("llm", model, purpose, role.name(), prompt);
            Optional<String> hit = cache.get(key);
            if (hit.isPresent()) {
                return hit.get();
            }
            String out = delegate.call(role, purpose, prompt);
            if (out != null && !out.isBlank()) {
                cache.put(key, "llm", model, purpose, out);
            }
            return out;
        };
    }

    /**
     * 包裝 Jev 品質判斷。
     *
     * @param questionsVersion 題目內容的版本（題目文字一改要遞增，舊結果失效）
     */
    public static DocumentDigester.Judge judge(DocumentDigester.Judge delegate, Cache cache, String model,
            String questionsVersion) {
        return (summary, source) -> {
            String key = AiResultCacheStore.key("jev", model, "digest-quality", questionsVersion, summary, source);
            Optional<String> hit = cache.get(key);
            if (hit.isPresent()) {
                String[] p = hit.get().split(",");
                return new DocumentDigester.Quality(Double.parseDouble(p[0]), Double.parseDouble(p[1]));
            }
            DocumentDigester.Quality q = delegate.judge(summary, source);
            cache.put(key, "jev", model, "digest-quality",
                    String.format(Locale.ROOT, "%s,%s", q.support(), q.coverage()));
            return q;
        };
    }

    /** 包裝圖片切塊判斷（同樣的圖片文字只問一次 Jev）。 */
    public static java.util.function.ToDoubleFunction<String> figure(java.util.function.ToDoubleFunction<String> delegate,
            Cache cache, String model) {
        return content -> {
            String key = AiResultCacheStore.key("jev", model, "figure-informative", FigureFilter.QUESTION_VERSION, content);
            Optional<String> hit = cache.get(key);
            if (hit.isPresent()) {
                return Double.parseDouble(hit.get());
            }
            double p = delegate.applyAsDouble(content);
            cache.put(key, "jev", model, "figure-informative", String.format(Locale.ROOT, "%s", p));
            return p;
        };
    }
}
