package io.docrefinery.llm.chat;

import io.docrefinery.llm.audit.AiCallException;
import io.docrefinery.llm.audit.AiCallRecorder;
import io.docrefinery.llm.audit.AuditSettings;
import io.docrefinery.llm.audit.CallAuditor;
import io.docrefinery.llm.audit.Masker;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;

/**
 * 可稽核的 ChatModel 裝飾器：送出前遮罩系統與使用者訊息、每次呼叫寫稽核紀錄、空回應視為失敗。
 * 刻意實作 Spring AI 的 {@link ChatModel}：之後 Embabel 也注入這個 bean，遮罩與稽核不會被繞過。
 * 只支援同步 call；stream 未實作（目前沒有串流需求，避免繞過稽核）。
 */
public class AuditingChatModel implements ChatModel {

    private final ChatModel delegate;
    private final Masker masker;
    private final CallAuditor auditor;
    /** 設定的模型 ID；供應商回應未帶模型名時使用。 */
    private final String model;

    public AuditingChatModel(ChatModel delegate, AiCallRecorder recorder, Masker masker,
            java.util.function.Supplier<AuditSettings> settings, String provider, String model) {
        this.delegate = delegate;
        this.masker = masker;
        this.auditor = new CallAuditor(recorder, settings, provider);
        this.model = model;
    }

    public AuditingChatModel(ChatModel delegate, AiCallRecorder recorder, Masker masker, AuditSettings settings,
            String provider, String model) {
        this.delegate = delegate;
        this.masker = masker;
        this.auditor = new CallAuditor(recorder, settings, provider);
        this.model = model;
    }

    /**
     * 遮罩 → 呼叫 → 檢查非空 → 寫紀錄。任何失敗都寫一筆 FAILED 紀錄並包成 {@link AiCallException}。
     */
    @Override
    public ChatResponse call(Prompt prompt) {
        AiCallContext.Current ctx = AiCallContext.current();
        Prompt masked = mask(prompt);
        // 稽核輸入含工具呼叫與工具回傳（已遮罩），不只純文字訊息
        String input = masked.getInstructions().stream().map(AuditingChatModel::auditText)
                .filter(t -> t != null && !t.isEmpty()).collect(Collectors.joining("\n"));
        Instant start = Instant.now();
        ChatResponse response;
        try {
            response = delegate.call(masked);
        } catch (RuntimeException e) {
            auditor.record(model, ctx.purpose(), ctx.correlationId(), input, null, null, null, null, e.toString(), start);
            throw new AiCallException("LLM 呼叫失敗：" + e.getMessage(), e, isTransient(e));
        }

        org.springframework.ai.chat.messages.AssistantMessage output =
                response == null || response.getResult() == null ? null : response.getResult().getOutput();
        String text = output == null ? null : output.getText();
        if (output != null && output.hasToolCalls()) {
            // 模型要求呼叫工具：可見文字可能為空，不算失敗；稽核記錄工具名稱與遮罩後的參數
            String calls = output.getToolCalls().stream()
                    .map(c -> "tool_call " + c.name() + "(" + masker.mask(c.arguments()) + ")")
                    .collect(Collectors.joining("\n"));
            text = text == null || text.isBlank() ? calls : text + "\n" + calls;
        }
        Usage usage = response == null || response.getMetadata() == null ? null : response.getMetadata().getUsage();
        Integer promptTokens = usage == null ? null : usage.getPromptTokens();
        Integer completionTokens = usage == null ? null : usage.getCompletionTokens();
        Integer cachedTokens = cachedTokens(usage);
        String finish = response == null || response.getResult() == null || response.getResult().getMetadata() == null
                ? null : response.getResult().getMetadata().getFinishReason();
        String usedModel = response != null && response.getMetadata() != null
                && response.getMetadata().getModel() != null && !response.getMetadata().getModel().isBlank()
                ? response.getMetadata().getModel() : model;

        if (text == null || text.isBlank()) {
            // 推理模型可能把 token 額度用在推理上，可見輸出為空；當失敗處理，交給上層決定重試
            String error = "模型回應為空（finish_reason=" + finish + "）";
            auditor.record(usedModel, ctx.purpose(), ctx.correlationId(), input, null, promptTokens, completionTokens,
                    finish, error, start);
            throw new AiCallException(error, true);
        }
        auditor.record(usedModel, ctx.purpose(), ctx.correlationId(), input, text, promptTokens, completionTokens,
                cachedTokens, finish, null, start);
        return response;
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return delegate.getDefaultOptions();
    }

    /**
     * 暫時性錯誤：429、5xx、連線／逾時（openai-java 的例外，Spring AI 2.0.1 不重新包裝，2026-11-07 實測 401 為
     * UnauthorizedException）。其他（400、401、403、404、程式錯誤）重試也不會成功。
     */
    static boolean isTransient(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof com.openai.errors.OpenAIServiceException s) {
                return s.statusCode() == 429 || s.statusCode() >= 500;
            }
            if (t instanceof com.openai.errors.OpenAIIoException || t instanceof com.openai.errors.OpenAIRetryableException
                    || t instanceof java.io.IOException) {
                return true;
            }
        }
        return false;
    }

    /**
     * 遮罩送出的內容：系統與使用者訊息的文字、助理訊息的文字與工具呼叫參數、工具回傳的內容
     * （MCP／工具結果可能夾帶個資，同樣要遮罩才出境）。
     */
    private Prompt mask(Prompt prompt) {
        List<Message> messages = new ArrayList<>();
        for (Message m : prompt.getInstructions()) {
            if (m instanceof UserMessage u) {
                messages.add(u.mutate().text(masker.mask(u.getText())).build());
            } else if (m instanceof SystemMessage s) {
                messages.add(s.mutate().text(masker.mask(s.getText())).build());
            } else if (m instanceof org.springframework.ai.chat.messages.ToolResponseMessage t) {
                messages.add(org.springframework.ai.chat.messages.ToolResponseMessage.builder()
                        .responses(t.getResponses().stream()
                                .map(r -> new org.springframework.ai.chat.messages.ToolResponseMessage.ToolResponse(
                                        r.id(), r.name(), masker.mask(r.responseData())))
                                .toList())
                        .metadata(t.getMetadata()).build());
            } else if (m instanceof org.springframework.ai.chat.messages.AssistantMessage a) {
                messages.add(a.mutate().content(a.getText() == null ? null : masker.mask(a.getText()))
                        .toolCalls(a.getToolCalls().stream()
                                .map(c -> new org.springframework.ai.chat.messages.AssistantMessage.ToolCall(c.id(),
                                        c.type(), c.name(), masker.mask(c.arguments())))
                                .toList())
                        .build());
            } else {
                messages.add(m);
            }
        }
        return prompt.mutate().messages(messages).build();
    }

    /** 稽核用的訊息文字：一般訊息取文字；工具回傳列出工具名稱與內容；助理訊息附工具呼叫。 */
    static String auditText(Message m) {
        if (m instanceof org.springframework.ai.chat.messages.ToolResponseMessage t) {
            return t.getResponses().stream().map(r -> "tool_response " + r.name() + ": " + r.responseData())
                    .collect(Collectors.joining("\n"));
        }
        if (m instanceof org.springframework.ai.chat.messages.AssistantMessage a && a.hasToolCalls()) {
            String calls = a.getToolCalls().stream().map(c -> "tool_call " + c.name() + "(" + c.arguments() + ")")
                    .collect(Collectors.joining("\n"));
            return a.getText() == null || a.getText().isBlank() ? calls : a.getText() + "\n" + calls;
        }
        if (m instanceof UserMessage u && !u.getMedia().isEmpty()) {
            // 圖片不存內容，只記雜湊（與 JevClient 相同）
            String images = u.getMedia().stream().map(AuditingChatModel::mediaHash)
                    .collect(Collectors.joining("\n"));
            return u.getText() == null || u.getText().isBlank() ? images : u.getText() + "\n" + images;
        }
        return m.getText();
    }

    /** 媒體的稽核文字：image sha256=…。 */
    private static String mediaHash(org.springframework.ai.content.Media media) {
        byte[] bytes;
        Object data = media.getData();
        if (data instanceof byte[] b) {
            bytes = b;
        } else {
            bytes = String.valueOf(data).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
        return media.getMimeType().getType() + " sha256=" + io.docrefinery.llm.audit.AiCallRecord.sha256Bytes(bytes);
    }

    /**
     * 供應商端 prompt caching 命中的輸入 token（OpenAI 相容 API 的 prompt_tokens_details.cached_tokens）。
     * 供應商沒回傳或型別不同時為 null。
     */
    static Integer cachedTokens(Usage usage) {
        if (usage == null || !(usage.getNativeUsage() instanceof com.openai.models.completions.CompletionUsage u)) {
            return null;
        }
        return u.promptTokensDetails().flatMap(d -> d.cachedTokens()).map(Long::intValue).orElse(null);
    }
}
