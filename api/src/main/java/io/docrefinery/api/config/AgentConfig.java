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

    /** 查詢 agent 的依賴（有檢索流程＝有向量模型時才建立）。 */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnExpression("!'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    io.docrefinery.api.agent.StoreQueryAgentPorts queryAgentPorts(
            io.docrefinery.pipeline.retrieval.RetrievalPipeline retrieval,
            io.docrefinery.api.settings.RuntimeSettings settings, io.docrefinery.storage.query.QueryRunStore runs,
            io.docrefinery.storage.table.FactQueryStore facts, ObjectProvider<io.docrefinery.llm.chat.LlmGateway> gateway,
            ObjectProvider<io.docrefinery.llm.jev.JevClient> jev, io.docrefinery.storage.ai.AiResultCacheStore cache,
            java.time.Clock clock, AiProperties ai,
            ObjectProvider<io.docrefinery.pipeline.table.query.TableDataService> tableData,
            io.docrefinery.storage.schema.ProjectSchemaStore schema, io.docrefinery.storage.graph.GraphStore graph,
            io.docrefinery.storage.chunk.ChunkDigestStore digests, org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        return new io.docrefinery.api.agent.StoreQueryAgentPorts(retrieval, settings, runs, facts,
                gateway.getIfAvailable(), jev.getIfAvailable(), cache, clock, ai.jev().model())
                .withTableData(tableData.getIfAvailable()).withSchema(schema).withGraph(graph, digests, jdbc)
                .withReports(gateway.getIfAvailable() == null ? null
                        : new io.docrefinery.api.agent.ReportComposer(gateway.getIfAvailable()).withChecker(
                                new io.docrefinery.api.agent.ReportChecker(jev.getIfAvailable()),
                                () -> settings.getDouble("query.min-support", null)));
    }

    /** 查詢服務（QueryAgent 由 @Agent 掃描註冊）。 */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnExpression("!'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    io.docrefinery.api.agent.QueryService queryService(com.embabel.agent.core.AgentPlatform platform,
            io.docrefinery.storage.query.QueryRunStore runs, java.time.Clock clock) {
        return new io.docrefinery.api.agent.QueryService(platform, runs, clock);
    }
}
