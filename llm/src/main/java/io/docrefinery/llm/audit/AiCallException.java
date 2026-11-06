package io.docrefinery.llm.audit;

/**
 * 對外 AI 呼叫失敗（HTTP 錯誤、空回應、輸出格式不符）。
 * {@link #retryable()} 標示是否為暫時性錯誤（429、5xx、連線逾時、空回應、壞 JSON），由 {@link RetryPolicy} 決定是否重試。
 */
public class AiCallException extends RuntimeException {

    /** 是否值得重試。 */
    private final boolean retryable;

    /** 不可重試的失敗。 */
    public AiCallException(String message) {
        this(message, false);
    }

    public AiCallException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }

    /** 不可重試的失敗。 */
    public AiCallException(String message, Throwable cause) {
        this(message, cause, false);
    }

    public AiCallException(String message, Throwable cause, boolean retryable) {
        super(message, cause);
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }
}
