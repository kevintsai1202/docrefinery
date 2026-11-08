package io.docrefinery.llm.chat;

import io.docrefinery.llm.audit.AiCallException;
import io.docrefinery.llm.audit.CallAuditor;
import io.docrefinery.llm.audit.RetryPolicy;
import java.util.function.Supplier;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;

/**
 * 主 pipeline 呼叫 LLM 的入口：依用途選推理強度、以 JSON schema（strict）約束輸出、
 * 解析失敗、空回應與暫時性錯誤依 {@link RetryPolicy} 重試。遮罩與稽核由注入的 {@link AuditingChatModel} 負責。
 */
public class LlmGateway {

    /** 已包好稽核的 ChatModel。 */
    private final ChatModel chatModel;
    /** 模型、推理強度、逾時（每次呼叫讀取，推理強度可在設定頁調整）。 */
    private final Supplier<LlmSettings> settingsSupplier;
    /** 重試政策（空回應、壞 JSON、429／5xx）。 */
    private final Supplier<RetryPolicy> retrySupplier;
    /** 記錄「輸出不合格」；null 表示不記（測試用）。 */
    private final CallAuditor rejections;

    public LlmGateway(ChatModel chatModel, LlmSettings settings, RetryPolicy retry, CallAuditor rejections) {
        this(chatModel, () -> settings, () -> retry, rejections);
    }

    public LlmGateway(ChatModel chatModel, Supplier<LlmSettings> settings, Supplier<RetryPolicy> retry,
            CallAuditor rejections) {
        this.chatModel = chatModel;
        this.settingsSupplier = settings;
        this.retrySupplier = retry;
        this.rejections = rejections;
    }

    /**
     * 結構化輸出：回傳解析成 type 的物件。
     *
     * @param purpose       用途，寫入稽核紀錄
     * @param correlationId 關聯的任務或文件 ID，可為 null
     * @throws AiCallException 不可重試的錯誤，或重試用盡
     */
    public <T> T structured(ModelRole role, String purpose, String prompt, Class<T> type, String correlationId) {
        BeanOutputConverter<T> converter = new BeanOutputConverter<>(type);
        OpenAiChatModel.ResponseFormat format = OpenAiChatModel.ResponseFormat.builder()
                .type(OpenAiChatModel.ResponseFormat.Type.JSON_SCHEMA)
                .jsonSchema(converter.getJsonSchema())
                .strict(true)
                .build();
        Prompt request = new Prompt(prompt, options(role).responseFormat(format).build());
        return AiCallContext.call(purpose, correlationId, () -> retrySupplier.get().execute(() -> {
            String text = chatModel.call(request).getResult().getOutput().getText();
            T value;
            try {
                value = converter.convert(text);
            } catch (RuntimeException e) {
                // 約一成機率回壞 JSON，重問通常就好：標為可重試，並補記拒收
                String reason = "模型輸出不是有效 JSON：" + e.getMessage();
                reject(purpose, correlationId, text, reason);
                throw new AiCallException(reason, e, true);
            }
            if (value == null) {
                String reason = "模型輸出不是有效 JSON：結果為 null";
                reject(purpose, correlationId, text, reason);
                throw new AiCallException(reason, true);
            }
            return value;
        }));
    }

    /**
     * 純文字輸出（問答、說明）。空回應與暫時性錯誤依重試政策重試。
     */
    public String text(ModelRole role, String purpose, String prompt, String correlationId) {
        Prompt request = new Prompt(prompt, options(role).build());
        return AiCallContext.call(purpose, correlationId,
                () -> retrySupplier.get().execute(() -> chatModel.call(request).getResult().getOutput().getText()));
    }

    /**
     * 文字＋圖片：例如掃描表格的截圖。圖片不經遮罩（遮罩只處理文字），稽核只記圖片雜湊。
     *
     * @param image PNG 或 JPEG 內容
     * @param mime  圖片型別，例如 image/png
     */
    public String textWithImage(ModelRole role, String purpose, String prompt, byte[] image, String mime,
            String correlationId) {
        org.springframework.ai.content.Media media = new org.springframework.ai.content.Media(
                org.springframework.util.MimeType.valueOf(mime), new org.springframework.core.io.ByteArrayResource(image));
        Prompt request = new Prompt(java.util.List.of(org.springframework.ai.chat.messages.UserMessage.builder().text(prompt)
                .media(media).build()), options(role).build());
        return AiCallContext.call(purpose, correlationId,
                () -> retrySupplier.get().execute(() -> chatModel.call(request).getResult().getOutput().getText()));
    }

    private void reject(String purpose, String correlationId, String output, String reason) {
        if (rejections != null) {
            rejections.recordRejected(settingsSupplier.get().model(), purpose, correlationId, output, reason);
        }
    }

    /** 依用途建立選項：模型、推理強度、逾時。 */
    private OpenAiChatOptions.Builder options(ModelRole role) {
        LlmSettings settings = settingsSupplier.get();
        OpenAiChatOptions.Builder b = OpenAiChatOptions.builder().model(settings.model());
        String effort = settings.reasoningEffort() == null ? null : settings.reasoningEffort().get(role);
        if (effort != null && !effort.isBlank()) {
            b.reasoningEffort(effort);
        }
        if (settings.timeout() != null) {
            b.timeout(settings.timeout());
        }
        return b;
    }
}
