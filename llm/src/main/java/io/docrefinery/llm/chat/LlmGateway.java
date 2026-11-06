package io.docrefinery.llm.chat;

import io.docrefinery.llm.audit.AiCallException;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;

/**
 * 主 pipeline 呼叫 LLM 的入口：依用途選推理強度、以 JSON schema（strict）約束輸出、
 * 解析失敗或空回應重試一次。遮罩與稽核由注入的 {@link AuditingChatModel} 負責。
 */
public class LlmGateway {

    /** 已包好稽核的 ChatModel。 */
    private final ChatModel chatModel;
    private final LlmSettings settings;

    public LlmGateway(ChatModel chatModel, LlmSettings settings) {
        this.chatModel = chatModel;
        this.settings = settings;
    }

    /**
     * 結構化輸出：回傳解析成 type 的物件。
     *
     * @param purpose       用途，寫入稽核紀錄
     * @param correlationId 關聯的任務或文件 ID，可為 null
     * @throws AiCallException 兩次都失敗（呼叫錯誤、空回應或 JSON 不符）
     */
    public <T> T structured(ModelRole role, String purpose, String prompt, Class<T> type, String correlationId) {
        BeanOutputConverter<T> converter = new BeanOutputConverter<>(type);
        OpenAiChatModel.ResponseFormat format = OpenAiChatModel.ResponseFormat.builder()
                .type(OpenAiChatModel.ResponseFormat.Type.JSON_SCHEMA)
                .jsonSchema(converter.getJsonSchema())
                .strict(true)
                .build();
        Prompt request = new Prompt(prompt, options(role).responseFormat(format).build());
        return AiCallContext.call(purpose, correlationId, () -> {
            RuntimeException last = null;
            for (int attempt = 1; attempt <= 2; attempt++) {
                String text;
                try {
                    text = chatModel.call(request).getResult().getOutput().getText();
                } catch (AiCallException e) {
                    last = e;
                    continue;
                }
                try {
                    T value = converter.convert(text);
                    if (value != null) {
                        return value;
                    }
                    last = new AiCallException("模型輸出不是有效 JSON：結果為 null");
                } catch (RuntimeException e) {
                    last = new AiCallException("模型輸出不是有效 JSON：" + e.getMessage(), e);
                }
            }
            throw last instanceof AiCallException a ? a : new AiCallException(last.getMessage(), last);
        });
    }

    /**
     * 純文字輸出（問答、說明）。空回應由稽核層丟出例外，這裡重試一次。
     */
    public String text(ModelRole role, String purpose, String prompt, String correlationId) {
        Prompt request = new Prompt(prompt, options(role).build());
        return AiCallContext.call(purpose, correlationId, () -> {
            try {
                return chatModel.call(request).getResult().getOutput().getText();
            } catch (AiCallException e) {
                return chatModel.call(request).getResult().getOutput().getText();
            }
        });
    }

    /** 依用途建立選項：模型、推理強度、逾時。 */
    private OpenAiChatOptions.Builder options(ModelRole role) {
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
