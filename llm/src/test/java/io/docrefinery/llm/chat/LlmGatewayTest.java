package io.docrefinery.llm.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.docrefinery.llm.audit.AiCallException;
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
    private final LlmGateway gateway = new LlmGateway(chat, new LlmSettings("muse-spark-1.3-contributor",
            Map.of(ModelRole.EXTRACTION, "minimal", ModelRole.SUMMARY, "minimal", ModelRole.SYNTHESIS, "medium"),
            Duration.ofMinutes(3)));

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

    /** 壞 JSON 重試一次；第二次成功就回傳。 */
    @Test
    void retriesOnceOnInvalidJson() {
        chat.replies.add("{\"summary\": 未完");
        chat.replies.add("{\"summary\":\"ok\",\"numbers\":[]}");

        assertThat(gateway.structured(ModelRole.EXTRACTION, "extract", "抽取", Summary.class, null).summary())
                .isEqualTo("ok");
        assertThat(chat.prompts).hasSize(2);
    }

    @Test
    void failsAfterSecondInvalidJson() {
        chat.replies.add("不是 JSON");
        chat.replies.add("還是不是");

        assertThatThrownBy(() -> gateway.structured(ModelRole.EXTRACTION, "extract", "抽取", Summary.class, null))
                .isInstanceOf(AiCallException.class)
                .hasMessageContaining("JSON");
    }

    /** 空回應（由稽核層丟出）也重試一次。 */
    @Test
    void retriesOnceOnEmptyResponse() {
        chat.errors.add(new AiCallException("模型回應為空"));
        chat.replies.add("{\"summary\":\"ok\",\"numbers\":[]}");

        assertThat(gateway.structured(ModelRole.SUMMARY, "summary", "摘要", Summary.class, null).summary())
                .isEqualTo("ok");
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
