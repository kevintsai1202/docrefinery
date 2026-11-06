package io.docrefinery.llm.audit;

/**
 * 對外 AI 呼叫失敗（HTTP 錯誤、空回應、輸出格式不符）。呼叫端可依此決定重試或標記失敗。
 */
public class AiCallException extends RuntimeException {

    public AiCallException(String message) {
        super(message);
    }

    public AiCallException(String message, Throwable cause) {
        super(message, cause);
    }
}
