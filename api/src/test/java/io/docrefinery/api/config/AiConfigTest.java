package io.docrefinery.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.docrefinery.core.embedding.TextEmbedder;
import io.docrefinery.llm.chat.AuditingChatModel;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.api.index.ClassifyWorker;
import io.docrefinery.api.index.ClassifyWorkerScheduler;
import io.docrefinery.api.index.IndexWorker;
import io.docrefinery.api.index.SummarizeWorker;
import io.docrefinery.api.index.IndexWorkerScheduler;
import io.docrefinery.api.project.TopicSuggester;
import io.docrefinery.pipeline.search.HybridSearch;
import io.docrefinery.storage.ai.AiCallLogRepository;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * AI Bean 的條件組裝：金鑰空白不建立（新 clone、CI 沒有 .env 時應用仍可啟動），有金鑰才建立。
 * 只建 Bean、不發出網路請求。
 */
class AiConfigTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({DocrefineryProperties.class, AiProperties.class})
    static class Props {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Props.class, AiConfig.class)
            .withBean(AiCallLogRepository.class, () -> mock(AiCallLogRepository.class))
            .withBean(DocumentChunkStore.class, () -> mock(DocumentChunkStore.class))
            .withBean(io.docrefinery.core.storage.ObjectStore.class,
                    () -> mock(io.docrefinery.core.storage.ObjectStore.class))
            .withBean(io.docrefinery.storage.table.TableFactStore.class,
                    () -> mock(io.docrefinery.storage.table.TableFactStore.class))
            .withBean(io.docrefinery.storage.table.FactQueryStore.class,
                    () -> mock(io.docrefinery.storage.table.FactQueryStore.class))
            .withBean(io.docrefinery.storage.schema.ProjectSchemaStore.class,
                    () -> mock(io.docrefinery.storage.schema.ProjectSchemaStore.class))
            .withBean(io.docrefinery.storage.ai.AiResultCacheStore.class,
                    () -> mock(io.docrefinery.storage.ai.AiResultCacheStore.class))
            .withBean(io.docrefinery.storage.chunk.ChunkDigestStore.class,
                    () -> mock(io.docrefinery.storage.chunk.ChunkDigestStore.class))
            .withBean(ParsedDocumentRepository.class, () -> mock(ParsedDocumentRepository.class))
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(io.docrefinery.storage.chunk.ChunkTopicStore.class,
                    () -> mock(io.docrefinery.storage.chunk.ChunkTopicStore.class))
            .withBean(io.docrefinery.storage.project.ProjectTopicRepository.class,
                    () -> mock(io.docrefinery.storage.project.ProjectTopicRepository.class))
            .withBean(io.docrefinery.api.settings.RuntimeSettings.class,
                    () -> mock(io.docrefinery.api.settings.RuntimeSettings.class))
            .withBean(io.docrefinery.storage.summary.TopicSummaryStore.class,
                    () -> mock(io.docrefinery.storage.summary.TopicSummaryStore.class));

    @Test
    void blankKeysCreateNoAiBeans() {
        runner.withPropertyValues("docrefinery.ai.llm.api-key=", "docrefinery.ai.jev.api-key=",
                "docrefinery.ai.voyage.api-key=").run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx).doesNotHaveBean(AuditingChatModel.class);
                    assertThat(ctx).doesNotHaveBean(LlmGateway.class);
                    assertThat(ctx).doesNotHaveBean(JevClient.class);
                    assertThat(ctx).doesNotHaveBean(TextEmbedder.class);
                    // 沒有向量模型就不建索引，也沒有檢索
                    assertThat(ctx).doesNotHaveBean(IndexWorker.class);
                    assertThat(ctx).doesNotHaveBean(IndexWorkerScheduler.class);
                    assertThat(ctx).doesNotHaveBean(HybridSearch.class);
                    assertThat(ctx).doesNotHaveBean(io.docrefinery.pipeline.search.TieredSearch.class);
                    // 沒有 LLM 就沒有 AI 建議議題（API 回 503）
                    assertThat(ctx).doesNotHaveBean(TopicSuggester.class);
                });
    }

    /** 只有 Jev 沒有向量模型：沒有切塊可歸類，不建立歸類 worker。 */
    @Test
    void jevWithoutVoyageCreatesNoClassifyWorker() {
        runner.withPropertyValues("docrefinery.ai.llm.api-key=", "docrefinery.ai.jev.api-key=k2",
                "docrefinery.ai.voyage.api-key=").run(ctx -> {
                    assertThat(ctx).hasSingleBean(JevClient.class);
                    assertThat(ctx).doesNotHaveBean(ClassifyWorker.class);
                    assertThat(ctx).doesNotHaveBean(SummarizeWorker.class);
                });
    }

    /** 沒有 LLM：不摘要。 */
    @Test
    void withoutLlmCreatesNoSummarizeWorker() {
        runner.withPropertyValues("docrefinery.ai.llm.api-key=", "docrefinery.ai.jev.api-key=k2",
                "docrefinery.ai.voyage.api-key=k3").run(ctx -> {
                    assertThat(ctx).hasSingleBean(ClassifyWorker.class);
                    assertThat(ctx).doesNotHaveBean(SummarizeWorker.class);
                });
    }

    @Test
    void keysCreateAiBeans() {
        runner.withPropertyValues("docrefinery.ai.llm.api-key=k1", "docrefinery.ai.jev.api-key=k2",
                "docrefinery.ai.voyage.api-key=k3").run(ctx -> {
                    assertThat(ctx).hasSingleBean(LlmGateway.class);
                    assertThat(ctx).hasSingleBean(JevClient.class);
                    assertThat(ctx.getBean(TextEmbedder.class).modelId()).isEqualTo("voyage:voyage-4");
                    assertThat(ctx.getBean(TextEmbedder.class).dimensions()).isEqualTo(1024);
                    assertThat(ctx).hasSingleBean(IndexWorker.class);
                    assertThat(ctx).hasSingleBean(IndexWorkerScheduler.class);
                    assertThat(ctx).hasSingleBean(HybridSearch.class);
                    assertThat(ctx).hasSingleBean(io.docrefinery.pipeline.search.TieredSearch.class);
                    assertThat(ctx).hasSingleBean(TopicSuggester.class);
                    assertThat(ctx).hasSingleBean(ClassifyWorker.class);
                    assertThat(ctx).hasSingleBean(ClassifyWorkerScheduler.class);
                    assertThat(ctx).hasSingleBean(SummarizeWorker.class);
                });
    }
}
