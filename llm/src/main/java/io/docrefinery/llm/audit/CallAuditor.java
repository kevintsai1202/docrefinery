package io.docrefinery.llm.audit;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 組出稽核紀錄並交給 recorder 的共用小工具。三個供應商（LLM、Jev、Voyage）都用它，
 * 確保欄位一致、原文只在允許時保存、寫紀錄失敗不影響呼叫。
 */
public final class CallAuditor {

    private static final Logger log = LoggerFactory.getLogger(CallAuditor.class);

    private final AiCallRecorder recorder;
    /** 稽核設定（每次記錄時讀取：是否保存原文可在設定頁即時調整）。 */
    private final Supplier<AuditSettings> settingsSupplier;
    private final String provider;

    public CallAuditor(AiCallRecorder recorder, AuditSettings settings, String provider) {
        this(recorder, () -> settings, provider);
    }

    public CallAuditor(AiCallRecorder recorder, Supplier<AuditSettings> settings, String provider) {
        this.recorder = recorder;
        this.settingsSupplier = settings;
        this.provider = provider;
    }

    /**
     * 補一筆「輸出不合格」（REJECTED）：HTTP 已成功並記過 SUCCESS，但閘道拒收輸出。
     * 不重複計 token；輸入雜湊為空字串（閘道拿不到遮罩後的輸入，以用途、關聯 ID、時間對應原呼叫）。
     *
     * @param output 被拒收的輸出（只在允許存原文時保存）
     * @param reason 拒收原因
     */
    public void recordRejected(String model, String purpose, String correlationId, String output, String reason) {
        Instant now = Instant.now();
        AuditSettings settings = settingsSupplier.get();
        AiCallRecord r = new AiCallRecord(settings.tenant(), provider, model, purpose, correlationId,
                AiCallRecord.sha256(""), 0, output == null ? 0 : output.length(), null,
                settings.storeContent() ? output : null, null, null, null, AiCallRecord.Status.REJECTED, reason, 0L,
                now);
        try {
            recorder.record(r);
        } catch (RuntimeException e) {
            log.error("寫入 AI 稽核紀錄失敗 provider={} purpose={}: {}", provider, purpose, e.toString());
        }
    }

    /**
     * 寫一筆紀錄。
     *
     * @param maskedInput 遮罩後實際送出的輸入
     * @param output      輸出文字，失敗時為 null
     * @param error       失敗訊息，成功時為 null
     */
    public void record(String model, String purpose, String correlationId, String maskedInput, String output,
            Integer promptTokens, Integer completionTokens, String finishReason, String error, Instant start) {
        record(model, purpose, correlationId, maskedInput, output, promptTokens, completionTokens, null, finishReason,
                error, start);
    }

    /**
     * 寫一筆紀錄（含供應商端快取命中的輸入 token）。
     *
     * @param cachedTokens 快取命中的輸入 token，未回傳為 null
     */
    public void record(String model, String purpose, String correlationId, String maskedInput, String output,
            Integer promptTokens, Integer completionTokens, Integer cachedTokens, String finishReason, String error,
            Instant start) {
        boolean ok = error == null;
        AuditSettings settings = settingsSupplier.get();
        AiCallRecord r = new AiCallRecord(settings.tenant(), provider, model, purpose, correlationId,
                AiCallRecord.sha256(maskedInput), maskedInput == null ? 0 : maskedInput.length(),
                output == null ? 0 : output.length(),
                settings.storeContent() ? maskedInput : null,
                settings.storeContent() ? output : null,
                promptTokens, completionTokens, finishReason,
                ok ? AiCallRecord.Status.SUCCESS : AiCallRecord.Status.FAILED, error,
                Duration.between(start, Instant.now()).toMillis(), start, cachedTokens);
        try {
            recorder.record(r);
        } catch (RuntimeException e) {
            // 稽核寫入失敗只記 log，不把成功的 AI 呼叫變成失敗；log 不含原文
            log.error("寫入 AI 稽核紀錄失敗 provider={} purpose={}: {}", provider, purpose, e.toString());
        }
    }
}
