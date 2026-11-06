package io.docrefinery.llm.audit;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * 對外 AI 呼叫的重試政策（LLM、Jev、Voyage 共用）。
 * 只重試 {@link AiCallException#retryable()} 為 true 的失敗；最多重試 maxRetries 次（含首次共 maxRetries+1 次），
 * 等待時間從 initialBackoff 起每次加倍（1、2、4 秒…）。每次嘗試都是一次出境呼叫，各自寫一筆稽核紀錄。
 *
 * @param maxRetries     最多重試次數，0 表示不重試
 * @param initialBackoff 第一次重試前的等待
 * @param sleeper        等待實作（測試傳不等待的版本）
 */
public record RetryPolicy(int maxRetries, Duration initialBackoff, Sleeper sleeper) {

    /** 等待（可替換以便測試）。 */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    public RetryPolicy {
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries 不可為負：" + maxRetries);
        }
    }

    /** 以 Thread.sleep 等待的政策。 */
    public static RetryPolicy of(int maxRetries, Duration initialBackoff) {
        return new RetryPolicy(maxRetries, initialBackoff, d -> Thread.sleep(d.toMillis()));
    }

    /** 不重試。 */
    public static RetryPolicy noRetry() {
        return new RetryPolicy(0, Duration.ZERO, d -> { });
    }

    /**
     * 執行並依政策重試。
     *
     * @throws AiCallException 不可重試的失敗，或重試用盡時最後一次的失敗
     */
    public <T> T execute(Supplier<T> action) {
        Duration backoff = initialBackoff;
        for (int attempt = 0; ; attempt++) {
            try {
                return action.get();
            } catch (AiCallException e) {
                if (!e.retryable() || attempt >= maxRetries) {
                    throw e;
                }
            }
            try {
                sleeper.sleep(backoff);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new AiCallException("重試等待被中斷", ie);
            }
            backoff = backoff.multipliedBy(2);
        }
    }
}
