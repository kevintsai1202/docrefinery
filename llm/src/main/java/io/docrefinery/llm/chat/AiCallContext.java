package io.docrefinery.llm.chat;

import java.util.function.Supplier;

/**
 * 呼叫情境（用途、關聯 ID），以 ThreadLocal 傳給 {@link AuditingChatModel} 寫進稽核紀錄。
 * Spring AI 的 ChatModel 介面沒有地方帶這些資訊，所以用情境變數；巢狀呼叫結束後還原外層值。
 */
public final class AiCallContext {

    /** 目前執行緒的情境；未設定時用途記為 unspecified。 */
    private static final ThreadLocal<Current> CURRENT = new ThreadLocal<>();

    private AiCallContext() {
    }

    /** 情境內容。 */
    public record Current(String purpose, String correlationId) {
    }

    /** 在指定情境下執行 action。 */
    public static <T> T call(String purpose, String correlationId, Supplier<T> action) {
        Current previous = CURRENT.get();
        CURRENT.set(new Current(purpose, correlationId));
        try {
            return action.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    /** 取得目前情境；沒有時回傳 purpose=unspecified。 */
    public static Current current() {
        Current c = CURRENT.get();
        return c != null ? c : new Current("unspecified", null);
    }
}
