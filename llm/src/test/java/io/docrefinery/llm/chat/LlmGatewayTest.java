package io.docrefinery.llm.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.docrefinery.llm.audit.AiCallException;
import io.docrefinery.llm.audit.RetryPolicy;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;

/**
 * LLM 閘道：依用途選推理強度、強制 JSON schema、壞 JSON 重試一次。
 */
class LlmGatewayTest {

    /** 摘要的結構化輸出。 */
    record Summary(String summary, List<String> numbers) {
    }

    private final ScriptedChatModel chat = new ScriptedChatModel();
    /** 閘道寫的稽核紀錄（輸出不合格）。 */
    private final List<io.docrefinery.llm.audit.AiCallRecord> records = new ArrayList<>();
    private final LlmGateway gateway = new LlmGateway(chat, new LlmSettings("muse-spark-1.3-contributor",
            Map.of(ModelRole.EXTRACTION, "minimal", ModelRole.SUMMARY, "minimal", ModelRole.SYNTHESIS, "medium"),
            Duration.ofMinutes(3)), new RetryPolicy(3, Duration.ZERO, d -> { }),
            new io.docrefinery.llm.audit.CallAuditor(records::add,
                    new io.docrefinery.llm.audit.AuditSettings("default", false), "meta"));

    @Test
    void structuredOutputUsesRoleEffortAndJsonSchema() {
        chat.replies.add("{\"summary\":\"長照據點增加\",\"numbers\":[\"412處\"]}");

        Summary s = gateway.structured(ModelRole.SUMMARY, "summary", "摘要這段", Summary.class, "doc-1");

        assertThat(s.summary()).isEqualTo("長照據點增加");
        assertThat(s.numbers()).containsExactly("412處");
        OpenAiChatOptions options = (OpenAiChatOptions) chat.prompts.getFirst().getOptions();
        assertThat(options.getModel()).isEqualTo("muse-spark-1.3-contributor");
        assertThat(options.getReasoningEffort()).isEqualTo("minimal");
        assertThat(options.getResponseFormat().getType())
                .isEqualTo(org.springframework.ai.openai.OpenAiChatModel.ResponseFormat.Type.JSON_SCHEMA);
        assertThat(options.getResponseFormat().getJsonSchema()).contains("summary", "numbers");
    }

    @Test
    void synthesisUsesHigherEffort() {
        chat.replies.add("{\"summary\":\"x\",\"numbers\":[]}");

        gateway.structured(ModelRole.SYNTHESIS, "global-report", "綜合", Summary.class, null);

        assertThat(((OpenAiChatOptions) chat.prompts.getFirst().getOptions()).getReasoningEffort()).isEqualTo("medium");
    }

    /** 壞 JSON 可重試；重試中成功就回傳。 */
    @Test
    void retriesOnInvalidJson() {
        chat.replies.add("{\"summary\": 未完");
        chat.replies.add("不是 JSON");
        chat.replies.add("{\"summary\":\"ok\",\"numbers\":[]}");

        assertThat(gateway.structured(ModelRole.EXTRACTION, "extract", "抽取", Summary.class, null).summary())
                .isEqualTo("ok");
        assertThat(chat.prompts).hasSize(3);
        // HTTP 成功但被閘道拒收的兩次，各補一筆 REJECTED（含原因、用途、關聯 ID）
        assertThat(records).hasSize(2).allSatisfy(r -> {
            assertThat(r.status()).isEqualTo(io.docrefinery.llm.audit.AiCallRecord.Status.REJECTED);
            assertThat(r.purpose()).isEqualTo("extract");
            assertThat(r.error()).contains("JSON");
            assertThat(r.model()).isEqualTo("muse-spark-1.3-contributor");
        });
    }

    /** 最多重試 3 次（共 4 次呼叫）仍是壞 JSON 就失敗。 */
    @Test
    void failsAfterRetriesExhausted() {
        for (int i = 0; i < 5; i++) {
            chat.replies.add("不是 JSON");
        }

        assertThatThrownBy(() -> gateway.structured(ModelRole.EXTRACTION, "extract", "抽取", Summary.class, null))
                .isInstanceOf(AiCallException.class)
                .hasMessageContaining("JSON");
        assertThat(chat.prompts).hasSize(4);
    }

    /** 空回應、429／5xx（稽核層標為可重試）會重試。 */
    @Test
    void retriesRetryableCallErrors() {
        chat.errors.add(new AiCallException("模型回應為空", true));
        chat.errors.add(new AiCallException("HTTP 503", true));
        chat.replies.add("{\"summary\":\"ok\",\"numbers\":[]}");

        assertThat(gateway.structured(ModelRole.SUMMARY, "summary", "摘要", Summary.class, null).summary())
                .isEqualTo("ok");
        assertThat(chat.prompts).hasSize(3);
    }

    /** 401 等不可重試的錯誤直接失敗。 */
    @Test
    void doesNotRetryNonRetryableErrors() {
        chat.errors.add(new AiCallException("HTTP 401", false));

        assertThatThrownBy(() -> gateway.text(ModelRole.SUMMARY, "qa", "1+1?", null)).isInstanceOf(AiCallException.class);
        assertThat(chat.prompts).hasSize(1);
    }

    @Test
    void plainText() {
        chat.replies.add("一加一等於二。");

        assertThat(gateway.text(ModelRole.SUMMARY, "qa", "1+1?", null)).isEqualTo("一加一等於二。");
    }

    /** 依序回覆預設內容或丟出預設錯誤的 ChatModel。 */
    static final class ScriptedChatModel implements ChatModel {
        final Deque<String> replies = new ArrayDeque<>();
        final Deque<RuntimeException> errors = new ArrayDeque<>();
        final List<Prompt> prompts = new ArrayList<>();

        @Override
        public ChatResponse call(Prompt prompt) {
            prompts.add(prompt);
            if (!errors.isEmpty()) {
                throw errors.poll();
            }
            return new ChatResponse(List.of(new Generation(new AssistantMessage(replies.poll()))));
        }
    }
}
