package io.docrefinery.llm.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.docrefinery.llm.audit.AiCallException;
import io.docrefinery.llm.audit.AiCallRecord;
import io.docrefinery.llm.audit.AuditSettings;
import io.docrefinery.llm.audit.Maskers;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

/**
 * 可稽核的 ChatModel：送出前遮罩、每次呼叫寫紀錄、空回應視為失敗。
 * Embabel 之後也用這個 ChatModel，稽核與遮罩不會被繞過。
 */
class AuditingChatModelTest {

    private final List<AiCallRecord> records = new ArrayList<>();
    private final FakeChatModel delegate = new FakeChatModel();
    private final AuditingChatModel model = new AuditingChatModel(delegate, records::add, Maskers.taiwanNationalId(),
            new AuditSettings("default", false), "meta", "muse-spark-1.3-contributor");

    @Test
    void masksBeforeSendingAndRecordsSuccess() {
        delegate.reply = "收到";

        String text = AiCallContext.call("summary", "task-1", () -> model.call(
                new Prompt(List.of(new SystemMessage("系統提示"), new UserMessage("聯絡人 A123456789"))))
                .getResult().getOutput().getText());

        assertThat(text).isEqualTo("收到");
        assertThat(delegate.lastPrompt.getUserMessage().getText()).isEqualTo("聯絡人 [身分證字號]");
        AiCallRecord r = records.getFirst();
        assertThat(r.status()).isEqualTo(AiCallRecord.Status.SUCCESS);
        assertThat(r.purpose()).isEqualTo("summary");
        assertThat(r.correlationId()).isEqualTo("task-1");
        assertThat(r.provider()).isEqualTo("meta");
        assertThat(r.promptTokens()).isEqualTo(22);
        assertThat(r.completionTokens()).isEqualTo(295);
        assertThat(r.finishReason()).isEqualTo("stop");
        assertThat(r.inputSha256()).hasSize(64);
        // 預設不存原文，只存雜湊與長度
        assertThat(r.inputText()).isNull();
        assertThat(r.outputText()).isNull();
        assertThat(r.outputChars()).isEqualTo(2);
    }

    /** 帶圖片的訊息：遮罩文字但保留圖片；稽核輸入記圖片 SHA-256，不存圖片內容。 */
    @Test
    void keepsImageMediaAndAuditsItsHash() {
        delegate.reply = "ok";
        List<AiCallRecord> stored = new ArrayList<>();
        AuditingChatModel withContent = new AuditingChatModel(delegate, stored::add, Maskers.taiwanNationalId(),
                new AuditSettings("default", true), "meta", "muse-spark-1.3-contributor");
        byte[] png = {(byte) 0x89, 'P', 'N', 'G'};
        UserMessage message = UserMessage.builder().text("看表 A123456789")
                .media(new org.springframework.ai.content.Media(org.springframework.util.MimeTypeUtils.IMAGE_PNG,
                        new org.springframework.core.io.ByteArrayResource(png)))
                .build();

        AiCallContext.call("table", null, () -> withContent.call(new Prompt(message)));

        UserMessage sent = delegate.lastPrompt.getUserMessage();
        assertThat(sent.getText()).isEqualTo("看表 [身分證字號]");
        assertThat(sent.getMedia()).hasSize(1);
        assertThat(stored.getFirst().inputText()).contains("看表 [身分證字號]")
                .contains("image sha256=" + AiCallRecord.sha256Bytes(png));
    }

    /** 工具呼叫（MCP）：工具回傳內容與助理的工具呼叫參數送出前也要遮罩，稽核紀錄記工具名稱。 */
    @Test
    void masksToolCallsAndToolResponses() {
        delegate.reply = "已查到";
        AssistantMessage assistant = AssistantMessage.builder().content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall("c1", "function", "query_table_facts",
                        "{\"note\":\"A123456789\"}")))
                .build();
        org.springframework.ai.chat.messages.ToolResponseMessage tool =
                org.springframework.ai.chat.messages.ToolResponseMessage.builder()
                        .responses(List.of(new org.springframework.ai.chat.messages.ToolResponseMessage.ToolResponse(
                                "c1", "query_table_facts", "{\"owner\":\"B223456789\"}")))
                        .build();

        AiCallContext.call("mcp", "t", () -> model.call(new Prompt(List.of(new UserMessage("查數據"), assistant, tool))));

        var sent = delegate.lastPrompt.getInstructions();
        assertThat(((AssistantMessage) sent.get(1)).getToolCalls().getFirst().arguments())
                .contains("[身分證字號]").doesNotContain("A123456789");
        assertThat(((org.springframework.ai.chat.messages.ToolResponseMessage) sent.get(2)).getResponses().getFirst()
                .responseData()).contains("[身分證字號]").doesNotContain("B223456789");
        assertThat(AuditingChatModel.auditText(sent.get(2))).startsWith("tool_response query_table_facts");
        assertThat(records.getFirst().status()).isEqualTo(AiCallRecord.Status.SUCCESS);
    }

    /** 推理模型可能把輸出額度用在推理上，可見回應是空的：一律視為失敗。 */
    @Test
    void emptyContentIsFailure() {
        delegate.reply = "";

        assertThatThrownBy(() -> model.call(new Prompt("問題")))
                .isInstanceOf(AiCallException.class)
                .hasMessageContaining("空");
        assertThat(records.getFirst().status()).isEqualTo(AiCallRecord.Status.FAILED);
    }

    @Test
    void delegateErrorIsRecordedAndWrapped() {
        delegate.error = new IllegalStateException("HTTP 500");

        assertThatThrownBy(() -> model.call(new Prompt("問題"))).isInstanceOf(AiCallException.class)
                .hasMessageContaining("HTTP 500");
        assertThat(records.getFirst().status()).isEqualTo(AiCallRecord.Status.FAILED);
        assertThat(records.getFirst().error()).contains("HTTP 500");
    }

    /** 例外分類：429／5xx／連線錯誤與空回應可重試；401 等請求錯誤不可重試。 */
    @Test
    void classifiesRetryableErrors() {
        com.openai.core.http.Headers h = com.openai.core.http.Headers.builder().build();
        delegate.error = com.openai.errors.RateLimitException.builder().headers(h).build();
        assertThatThrownBy(() -> model.call(new Prompt("問題")))
                .isInstanceOfSatisfying(AiCallException.class, e -> assertThat(e.retryable()).isTrue());

        delegate.error = com.openai.errors.InternalServerException.builder().statusCode(503).headers(h).build();
        assertThatThrownBy(() -> model.call(new Prompt("問題")))
                .isInstanceOfSatisfying(AiCallException.class, e -> assertThat(e.retryable()).isTrue());

        delegate.error = new com.openai.errors.OpenAIIoException("連線逾時");
        assertThatThrownBy(() -> model.call(new Prompt("問題")))
                .isInstanceOfSatisfying(AiCallException.class, e -> assertThat(e.retryable()).isTrue());

        delegate.error = com.openai.errors.UnauthorizedException.builder().headers(h).build();
        assertThatThrownBy(() -> model.call(new Prompt("問題")))
                .isInstanceOfSatisfying(AiCallException.class, e -> assertThat(e.retryable()).isFalse());

        delegate.error = null;
        delegate.reply = "";
        assertThatThrownBy(() -> model.call(new Prompt("問題")))
                .isInstanceOfSatisfying(AiCallException.class, e -> assertThat(e.retryable()).isTrue());
    }

    /** 設定允許時才存原文（存的是遮罩後的內容）。 */
    @Test
    void storesMaskedContentWhenEnabled() {
        AuditingChatModel withContent = new AuditingChatModel(delegate, records::add, Maskers.taiwanNationalId(),
                new AuditSettings("default", true), "meta", "m");
        delegate.reply = "好";

        withContent.call(new Prompt("聯絡人 A123456789"));

        assertThat(records.getFirst().inputText()).contains("[身分證字號]").doesNotContain("A123456789");
        assertThat(records.getFirst().outputText()).isEqualTo("好");
    }

    /** 測試用的 ChatModel：回傳指定文字與固定用量。 */
    static final class FakeChatModel implements ChatModel {
        String reply = "ok";
        RuntimeException error;
        Prompt lastPrompt;

        @Override
        public ChatResponse call(Prompt prompt) {
            lastPrompt = prompt;
            if (error != null) {
                throw error;
            }
            Generation g = new Generation(new AssistantMessage(reply),
                    ChatGenerationMetadata.builder().finishReason("stop").build());
            return new ChatResponse(List.of(g), ChatResponseMetadata.builder()
                    .usage(new DefaultUsage(22, 295)).model("muse-spark-1.3-contributor").build());
        }
    }
}
