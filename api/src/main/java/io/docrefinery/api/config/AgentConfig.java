package io.docrefinery.api.config;

import com.embabel.agent.spi.support.springai.SpringAiLlmService;
import com.embabel.common.ai.model.DefaultOptionsConverter;
import io.docrefinery.llm.chat.AuditingChatModel;
import java.time.LocalDate;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Embabel（查詢 agent，RAG 階段 4）：Embabel 啟動時需要至少一個模型。
 * 這裡註冊包住稽核 ChatModel 的 LlmService——agent 的 action 一律自己走 LlmGateway，Embabel 本身若呼叫 LLM
 * 也同樣經過遮罩與稽核。沒有 LLM 金鑰時給一個拒絕呼叫的替身，讓應用（與整合測試）照常啟動。
 */
@Configuration(proxyBeanMethods = false)
public class AgentConfig {

    /** Embabel 預設模型名稱（application.yml 的 embabel.models.default-llm）。 */
    public static final String LLM_NAME = "docrefinery-llm";

    @Bean
    SpringAiLlmService docrefineryLlmService(ObjectProvider<AuditingChatModel> chatModel) {
        ChatModel model = chatModel.getIfAvailable();
        if (model == null) {
            model = new ChatModel() {
                @Override
                public ChatResponse call(Prompt prompt) {
                    throw new IllegalStateException("未設定 LLM 金鑰（.env 的 API_KEY），查詢 agent 無法使用 LLM");
                }
            };
        }
        return new SpringAiLlmService(LLM_NAME, "docrefinery", model, DefaultOptionsConverter.INSTANCE,
                LocalDate.of(2026, 1, 1));
    }
}
