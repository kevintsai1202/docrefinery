package io.docrefinery.llm.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * 重試政策：只重試暫時性錯誤，最多 maxRetries 次（含首次共 maxRetries+1 次），等待時間倍增。
 */
class RetryPolicyTest {

    private final List<Duration> sleeps = new ArrayList<>();
    private final RetryPolicy policy = new RetryPolicy(3, Duration.ofSeconds(1), sleeps::add);

    @Test
    void retriesTransientUntilSuccess() {
        AtomicInteger calls = new AtomicInteger();

        String r = policy.execute(() -> {
            if (calls.incrementAndGet() < 3) {
                throw new AiCallException("HTTP 503", true);
            }
            return "ok";
        });

        assertThat(r).isEqualTo("ok");
        assertThat(calls).hasValue(3);
        assertThat(sleeps).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2));
    }

    @Test
    void givesUpAfterMaxRetries() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> policy.execute(() -> {
            calls.incrementAndGet();
            throw new AiCallException("HTTP 503", true);
        })).isInstanceOf(AiCallException.class).hasMessageContaining("503");

        assertThat(calls).hasValue(4);
        assertThat(sleeps).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4));
    }

    /** 401、400 這類請求本身的錯誤重試也不會成功，不重試。 */
    @Test
    void doesNotRetryNonTransient() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> policy.execute(() -> {
            calls.incrementAndGet();
            throw new AiCallException("HTTP 401", false);
        })).isInstanceOf(AiCallException.class);

        assertThat(calls).hasValue(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void zeroRetriesRunsOnce() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> RetryPolicy.noRetry().execute(() -> {
            calls.incrementAndGet();
            throw new AiCallException("HTTP 503", true);
        })).isInstanceOf(AiCallException.class);

        assertThat(calls).hasValue(1);
    }
}
