package io.docrefinery.pipeline.digest;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.llm.chat.ModelRole;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** 結果快取：同輸入只呼叫一次；輸入、推理強度或題目版本不同就重新呼叫。 */
class CachedDigestCallsTest {

    private final Map<String, String> store = new HashMap<>();
    private final CachedDigestCalls.Cache cache = new CachedDigestCalls.Cache() {
        @Override
        public Optional<String> get(String key) {
            return Optional.ofNullable(store.get(key));
        }

        @Override
        public void put(String key, String kind, String model, String purpose, String result) {
            store.putIfAbsent(key, result);
        }
    };

    @Test
    void llmCallsAreReusedForIdenticalInput() {
        AtomicInteger calls = new AtomicInteger();
        DocumentDigester.Summarize llm = CachedDigestCalls.llm((r, p, prompt) -> "摘要" + calls.incrementAndGet(),
                cache, "muse");

        assertThat(llm.call(ModelRole.SYNTHESIS, "digest-section", "A")).isEqualTo("摘要1");
        assertThat(llm.call(ModelRole.SYNTHESIS, "digest-section", "A")).isEqualTo("摘要1");
        assertThat(llm.call(ModelRole.SYNTHESIS, "digest-section", "B")).isEqualTo("摘要2");
        assertThat(llm.call(ModelRole.SUMMARY, "digest-section", "A")).isEqualTo("摘要3");
        assertThat(calls).hasValue(3);
    }

    @Test
    void judgeResultsAreReusedPerQuestionsVersion() {
        AtomicInteger calls = new AtomicInteger();
        DocumentDigester.Judge raw = (s, src) -> {
            calls.incrementAndGet();
            return new DocumentDigester.Quality(0.75, 0.25);
        };
        DocumentDigester.Judge v1 = CachedDigestCalls.judge(raw, cache, "jev", "1");

        assertThat(v1.judge("摘要", "原文")).isEqualTo(new DocumentDigester.Quality(0.75, 0.25));
        assertThat(v1.judge("摘要", "原文")).isEqualTo(new DocumentDigester.Quality(0.75, 0.25));
        CachedDigestCalls.judge(raw, cache, "jev", "2").judge("摘要", "原文");
        assertThat(calls).hasValue(2);
    }
}
