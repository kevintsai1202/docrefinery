package io.docrefinery.api.config;

import io.docrefinery.api.ai.JpaAiCallRecorder;
import io.docrefinery.api.index.ClassifyWorker;
import io.docrefinery.api.index.ClassifyWorkerScheduler;
import io.docrefinery.api.index.IndexWorker;
import io.docrefinery.api.index.SummarizeWorker;
import io.docrefinery.api.index.SummarizeWorkerScheduler;
import io.docrefinery.api.index.IndexWorkerScheduler;
import io.docrefinery.api.project.TopicSuggester;
import io.docrefinery.core.embedding.TextEmbedder;
import io.docrefinery.llm.audit.AiCallRecorder;
import io.docrefinery.llm.audit.AuditSettings;
import io.docrefinery.llm.audit.CallAuditor;
import io.docrefinery.llm.audit.Masker;
import io.docrefinery.llm.audit.Maskers;
import io.docrefinery.llm.audit.RetryPolicy;
import io.docrefinery.llm.chat.AuditingChatModel;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.LlmSettings;
import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.llm.embedding.VoyageEmbedder;
import io.docrefinery.llm.embedding.VoyageSettings;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevSettings;
import io.docrefinery.pipeline.chunk.ChunkerOptions;
import io.docrefinery.pipeline.chunk.StructuralChunker;
import io.docrefinery.pipeline.index.ChunkIndexer;
import io.docrefinery.pipeline.search.HybridSearch;
import io.docrefinery.pipeline.summary.SummaryOptions;
import io.docrefinery.pipeline.summary.TopicSummarizer;
import io.docrefinery.pipeline.search.SearchOptions;
import io.docrefinery.pipeline.search.TieredSearch;
import io.docrefinery.storage.ai.AiCallLogRepository;
import io.docrefinery.pipeline.classify.ChunkClassifier;
import io.docrefinery.storage.chunk.ChunkTopicStore;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import io.docrefinery.storage.project.ProjectTopicRepository;
import io.docrefinery.storage.summary.TopicSummaryStore;
import io.docrefinery.storage.document.ParsedDocumentRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 對外 AI 呼叫的 Bean 組裝（M2c）。所有出境都經遮罩與稽核：
 * LLM 用 {@link AuditingChatModel} 包住 Spring AI 的 OpenAiChatModel（Embabel 之後注入同一個 ChatModel），
 * Jev 與 Voyage 以 RestClient 直接呼叫。金鑰空白的服務不建立 Bean；沒有向量模型時也不建索引、不提供檢索。
 */
@Configuration(proxyBeanMethods = false)
public class AiConfig {

    @Bean
    AiCallRecorder aiCallRecorder(AiCallLogRepository repository) {
        return new JpaAiCallRecorder(repository);
    }

    /** 出境遮罩規則；之後依 Industry Profile 組合。 */
    @Bean
    Masker outboundMasker() {
        return Maskers.taiwanNationalId();
    }

    /** 對外 AI 呼叫共用的重試政策。 */
    @Bean
    RetryPolicy aiRetryPolicy(AiProperties ai) {
        return RetryPolicy.of(ai.maxRetries(), ai.retryBackoff());
    }

    @Bean
    AuditSettings auditSettings(DocrefineryProperties props, AiProperties ai) {
        return new AuditSettings(props.tenant(), ai.storeContent());
    }

    /** 可稽核的 ChatModel（也是之後 Embabel 使用的 ChatModel）。 */
    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.llm.api-key:}'.isBlank()")
    AuditingChatModel auditingChatModel(AiProperties ai, AiCallRecorder recorder, Masker masker,
            AuditSettings audit) {
        AiProperties.Llm l = ai.llm();
        org.springframework.ai.openai.OpenAiChatModel raw = org.springframework.ai.openai.OpenAiChatModel.builder()
                .options(org.springframework.ai.openai.OpenAiChatOptions.builder()
                        .apiKey(l.apiKey()).baseUrl(l.baseUrl()).model(l.model()).timeout(l.timeout())
                        // 重試交給 LlmGateway（空回應、壞 JSON 各重試一次），避免兩層重試疊加
                        .maxRetries(0)
                        .build())
                .build();
        return new AuditingChatModel(raw, recorder, masker, audit, "meta", l.model());
    }

    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.llm.api-key:}'.isBlank()")
    LlmGateway llmGateway(AuditingChatModel chatModel, AiProperties ai, RetryPolicy retry, AiCallRecorder recorder,
            AuditSettings audit) {
        AiProperties.Llm l = ai.llm();
        return new LlmGateway(chatModel, new LlmSettings(l.model(), Map.of(
                ModelRole.EXTRACTION, l.extractionEffort(),
                ModelRole.SUMMARY, l.summaryEffort(),
                ModelRole.SYNTHESIS, l.synthesisEffort()), l.timeout()), retry,
                // 被閘道拒收的輸出（壞 JSON）補記 REJECTED
                new CallAuditor(recorder, audit, "meta"));
    }

    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.jev.api-key:}'.isBlank()")
    JevClient jevClient(AiProperties ai, AiCallRecorder recorder, Masker masker, AuditSettings audit,
            RetryPolicy retry) {
        AiProperties.Jev j = ai.jev();
        return new JevClient(restClient(j.timeout()), new JevSettings(j.baseUrl(), j.apiKey(), j.model(),
                j.maxConcurrency()), recorder, masker, audit, retry);
    }

    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    TextEmbedder textEmbedder(AiProperties ai, AiCallRecorder recorder, Masker masker, AuditSettings audit,
            RetryPolicy retry) {
        AiProperties.Voyage v = ai.voyage();
        return new VoyageEmbedder(restClient(v.timeout()), new VoyageSettings(v.baseUrl(), v.apiKey(), v.model(),
                v.dimensions(), v.batchSize()), recorder, masker, audit, retry);
    }

    /** AI 建議議題（只在有 LLM 時建立；沒有時建議 API 回 503）。 */
    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.llm.api-key:}'.isBlank()")
    TopicSuggester topicSuggester(LlmGateway gateway) {
        return new TopicSuggester(gateway);
    }

    /** 議題歸類 worker（Jev 與向量模型都有才建立：沒有向量就沒有切塊）。 */
    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.jev.api-key:}'.isBlank() && !'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    ClassifyWorker classifyWorker(ChunkTopicStore topics, DocumentChunkStore chunks,
            ProjectTopicRepository projectTopics, JevClient jev, DocrefineryProperties props, Clock clock) {
        DocrefineryProperties.Classify c = props.classify();
        return new ClassifyWorker(topics, chunks, projectTopics,
                new ChunkClassifier(jev, c.reviewThreshold(), c.maxContentChars()), clock,
                props.worker().classifyLease());
    }

    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.jev.api-key:}'.isBlank() && !'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    ClassifyWorkerScheduler classifyWorkerScheduler(ClassifyWorker worker, DocrefineryProperties props) {
        return new ClassifyWorkerScheduler(worker, props);
    }

    /** 報告×議題摘要 worker（LLM、Jev、向量模型都有才建立）。 */
    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.llm.api-key:}'.isBlank() && !'${docrefinery.ai.jev.api-key:}'.isBlank() && !'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    SummarizeWorker summarizeWorker(TopicSummaryStore store, LlmGateway gateway, JevClient jev,
            DocrefineryProperties props, AiProperties ai, Clock clock) {
        DocrefineryProperties.Summary s = props.summary();
        return new SummarizeWorker(store, new TopicSummarizer(gateway, jev, new SummaryOptions(s.maxInputChars(),
                s.maxPoints(), s.maxSourceCharsSupport(), s.supportThreshold())), clock, props.worker().summaryLease(),
                s.includePendingReview(), ai.llm().model());
    }

    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.llm.api-key:}'.isBlank() && !'${docrefinery.ai.jev.api-key:}'.isBlank() && !'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    SummarizeWorkerScheduler summarizeWorkerScheduler(SummarizeWorker worker, DocrefineryProperties props) {
        return new SummarizeWorkerScheduler(worker, props);
    }

    /** 切塊參數；表格附註前綴之後改由 Industry Profile 提供。 */
    @Bean
    ChunkerOptions chunkerOptions() {
        return ChunkerOptions.defaults();
    }

    /** 背景建索引（只在有向量模型時建立）。 */
    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    IndexWorker indexWorker(DocumentChunkStore store, ParsedDocumentRepository documents, TextEmbedder embedder,
            ChunkerOptions chunkerOptions, Clock clock, DocrefineryProperties props) {
        return new IndexWorker(store, documents,
                new ChunkIndexer(new StructuralChunker(chunkerOptions), embedder, store), clock,
                props.worker().indexLease());
    }

    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    IndexWorkerScheduler indexWorkerScheduler(IndexWorker worker, DocrefineryProperties props) {
        return new IndexWorkerScheduler(worker, props);
    }

    /** 雙軌檢索（向量＋關鍵字）。 */
    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    HybridSearch hybridSearch(TextEmbedder embedder, DocumentChunkStore store, DocrefineryProperties props) {
        return new HybridSearch(embedder, store, props.search().candidates());
    }

    /** 多層檢索；有 Jev 時重排（沒有就不重排）。 */
    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    TieredSearch tieredSearch(HybridSearch hybrid, ObjectProvider<JevClient> jev, DocrefineryProperties props) {
        DocrefineryProperties.Search s = props.search();
        return new TieredSearch(hybrid, jev.getIfAvailable(),
                new SearchOptions(s.minHits(), s.minScore(), s.rerank(), s.rerankCandidates()));
    }

    /** 帶逾時的 RestClient（不記錄請求內容，避免金鑰與原文進 log）。 */
    private static RestClient restClient(Duration readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(readTimeout);
        return RestClient.builder().requestFactory(factory).build();
    }
}
