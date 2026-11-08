package io.docrefinery.llm.audit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

/**
 * 一次對外 AI 呼叫的稽核紀錄（出境了什麼、用哪個模型、花多少 token）。
 *
 * @param tenant           租戶代號
 * @param provider         供應商：meta、typesafe、voyage
 * @param model            模型 ID
 * @param purpose          用途，例如 summary、classify-topic、embed-document
 * @param correlationId    關聯的任務或文件 ID，可為 null
 * @param inputSha256      遮罩後輸入的 SHA-256
 * @param inputChars       遮罩後輸入的字元數
 * @param outputChars      輸出字元數（失敗為 0）
 * @param inputText        遮罩後輸入原文；僅 storeContent=true 時有值
 * @param outputText       輸出原文；僅 storeContent=true 時有值
 * @param promptTokens     輸入 token，供應商未回傳時為 null
 * @param completionTokens 輸出 token（含推理），未回傳時為 null
 * @param finishReason     結束原因，例如 stop、length
 * @param status           成功或失敗
 * @param error            失敗訊息
 * @param latencyMs        耗時毫秒
 * @param createdAt        呼叫開始時間
 * @param cachedTokens     供應商端 prompt caching 命中的輸入 token，未回傳為 null
 */
public record AiCallRecord(
        String tenant,
        String provider,
        String model,
        String purpose,
        String correlationId,
        String inputSha256,
        int inputChars,
        int outputChars,
        String inputText,
        String outputText,
        Integer promptTokens,
        Integer completionTokens,
        String finishReason,
        Status status,
        String error,
        long latencyMs,
        Instant createdAt,
        Integer cachedTokens) {

    /** 沒有快取 token 資訊（Jev、Voyage、拒收紀錄）。 */
    public AiCallRecord(String tenant, String provider, String model, String purpose, String correlationId,
            String inputSha256, int inputChars, int outputChars, String inputText, String outputText,
            Integer promptTokens, Integer completionTokens, String finishReason, Status status, String error,
            long latencyMs, Instant createdAt) {
        this(tenant, provider, model, purpose, correlationId, inputSha256, inputChars, outputChars, inputText,
                outputText, promptTokens, completionTokens, finishReason, status, error, latencyMs, createdAt, null);
    }

    /** 呼叫結果。 */
    public enum Status {
        /** 呼叫成功且輸出被採用（或尚待閘道檢查）。 */
        SUCCESS,
        /** 呼叫失敗（HTTP 錯誤、逾時、空回應）。 */
        FAILED,
        /**
         * 輸出不合格：HTTP 成功（該次呼叫另有一筆 SUCCESS 記錄 token 用量），但閘道檢查後拒收（壞 JSON 等）。
         * 這筆不重複計 token，error 為拒收原因。
         */
        REJECTED
    }

    /** 計算字串的 SHA-256 十六進位。 */
    /** 位元組的 SHA-256（十六進位）。 */
    public static String sha256Bytes(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
