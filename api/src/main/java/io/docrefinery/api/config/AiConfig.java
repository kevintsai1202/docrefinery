package io.docrefinery.api.config;

import io.docrefinery.api.ai.JpaAiCallRecorder;
import io.docrefinery.api.index.ClassifyWorker;
import io.docrefinery.api.index.ClassifyWorkerScheduler;
import io.docrefinery.api.index.IndexWorker;
import io.docrefinery.api.settings.RuntimeSettings;
import java.util.function.Supplier;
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

    /** 對外 AI 呼叫共用的重試政策（每次呼叫讀取，可在設定頁調整）。 */
    @Bean
    Supplier<RetryPolicy> aiRetryPolicy(RuntimeSettings settings) {
        return settings::retryPolicy;
    }

    /** 稽核設定（是否保存原文可在設定頁調整）。 */
    @Bean
    Supplier<AuditSettings> auditSettings(DocrefineryProperties props, RuntimeSettings settings) {
        return () -> new AuditSettings(props.tenant(), settings.storeContent());
    }

    /** 可稽核的 ChatModel（也是之後 Embabel 使用的 ChatModel）。 */
    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.llm.api-key:}'.isBlank()")
    AuditingChatModel auditingChatModel(AiProperties ai, AiCallRecorder recorder, Masker masker,
            Supplier<AuditSettings> audit) {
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
    LlmGateway llmGateway(AuditingChatModel chatModel, AiProperties ai, Supplier<RetryPolicy> retry,
            AiCallRecorder recorder, Supplier<AuditSettings> audit, RuntimeSettings settings) {
        AiProperties.Llm l = ai.llm();
        // 推理強度每次呼叫讀取（可在設定頁調整）
        return new LlmGateway(chatModel, () -> new LlmSettings(l.model(), settings.efforts(), l.timeout()), retry,
                // 被閘道拒收的輸出（壞 JSON）補記 REJECTED
                new CallAuditor(recorder, audit, "meta"));
    }

    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.jev.api-key:}'.isBlank()")
    JevClient jevClient(AiProperties ai, AiCallRecorder recorder, Masker masker, Supplier<AuditSettings> audit,
            Supplier<RetryPolicy> retry) {
        AiProperties.Jev j = ai.jev();
        return new JevClient(restClient(j.timeout()), new JevSettings(j.baseUrl(), j.apiKey(), j.model(),
                j.maxConcurrency()), recorder, masker, audit, retry);
    }

    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    TextEmbedder textEmbedder(AiProperties ai, AiCallRecorder recorder, Masker masker, Supplier<AuditSettings> audit,
            Supplier<RetryPolicy> retry) {
        AiProperties.Voyage v = ai.voyage();
        return new VoyageEmbedder(restClient(v.timeout()), new VoyageSettings(v.baseUrl(), v.apiKey(), v.model(),
                v.dimensions(), v.batchSize()), recorder, masker, audit, retry);
    }

    /** Voyage 重排（有 Voyage 金鑰與 RERANK_MODEL 時建立）。 */
    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.voyage.api-key:}'.isBlank() && !'${docrefinery.ai.voyage.rerank-model:}'.isBlank()")
    io.docrefinery.llm.rerank.VoyageReranker voyageReranker(AiProperties ai, AiCallRecorder recorder, Masker masker,
            Supplier<AuditSettings> audit, Supplier<RetryPolicy> retry) {
        AiProperties.Voyage v = ai.voyage();
        return new io.docrefinery.llm.rerank.VoyageReranker(restClient(v.timeout()),
                new io.docrefinery.llm.rerank.VoyageReranker.Settings(v.baseUrl(), v.apiKey(), v.rerankModel()),
                recorder, masker, audit, retry);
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
            ProjectTopicRepository projectTopics, JevClient jev, DocrefineryProperties props, Clock clock,
            RuntimeSettings settings) {
        DocrefineryProperties.Classify c = props.classify();
        return new ClassifyWorker(topics, chunks, projectTopics,
                new ChunkClassifier(jev, c.reviewThreshold(), c.maxContentChars()), clock,
                props.worker().classifyLease(), settings);
    }

    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.jev.api-key:}'.isBlank() && !'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    ClassifyWorkerScheduler classifyWorkerScheduler(ClassifyWorker worker, RuntimeSettings settings, DocrefineryProperties props) {
        return new ClassifyWorkerScheduler(worker, () -> props.worker().enabled() && settings.workerEnabled());
    }

    /** 報告×議題摘要 worker（LLM、Jev、向量模型都有才建立）。 */
    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.llm.api-key:}'.isBlank() && !'${docrefinery.ai.jev.api-key:}'.isBlank() && !'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    SummarizeWorker summarizeWorker(TopicSummaryStore store, LlmGateway gateway, JevClient jev,
            DocrefineryProperties props, AiProperties ai, Clock clock, RuntimeSettings settings) {
        DocrefineryProperties.Summary s = props.summary();
        return new SummarizeWorker(store, new TopicSummarizer(gateway, jev, new SummaryOptions(s.maxInputChars(),
                s.maxPoints(), s.maxSourceCharsSupport(), s.supportThreshold())), clock, props.worker().summaryLease(),
                s.includePendingReview(), ai.llm().model(), settings);
    }

    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.llm.api-key:}'.isBlank() && !'${docrefinery.ai.jev.api-key:}'.isBlank() && !'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    SummarizeWorkerScheduler summarizeWorkerScheduler(SummarizeWorker worker, RuntimeSettings settings, DocrefineryProperties props) {
        return new SummarizeWorkerScheduler(worker, () -> props.worker().enabled() && settings.workerEnabled());
    }

    /** 章節與文件摘要 worker（LLM 與向量模型都有才建立）；選項每次處理時由設定頁讀取。 */
    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.llm.api-key:}'.isBlank() && !'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    io.docrefinery.api.index.DigestWorker digestWorker(io.docrefinery.storage.chunk.ChunkDigestStore store,
            LlmGateway gateway, TextEmbedder embedder, ObjectProvider<JevClient> jev, RuntimeSettings settings,
            DocrefineryProperties props, AiProperties ai, Clock clock,
            io.docrefinery.storage.ai.AiResultCacheStore cacheStore, ParsedDocumentRepository parsedDocuments,
            io.docrefinery.core.storage.ObjectStore objects,
            io.docrefinery.storage.table.TableFactStore tableFacts) {
        io.docrefinery.pipeline.digest.CachedDigestCalls.Cache cache =
                io.docrefinery.pipeline.digest.CachedDigestCalls.of(cacheStore, clock);
        // 有 Jev 才做品質檢查；稽核紀錄帶解析結果 id；結果快取由設定 ai.result-cache 即時開關
        return new io.docrefinery.api.index.DigestWorker(store, id -> {
            String correlation = io.docrefinery.llm.audit.CorrelationIds.parsed(id);
            boolean cached = settings.getBool("ai.result-cache", null);
            io.docrefinery.pipeline.digest.DocumentDigester.Summarize llm =
                    (role, purpose, prompt) -> gateway.text(role, purpose, prompt, correlation);
            if (cached) {
                llm = io.docrefinery.pipeline.digest.CachedDigestCalls.llm(llm, cache, ai.llm().model());
            }
            JevClient j = jev.getIfAvailable();
            io.docrefinery.pipeline.digest.DocumentDigester.Judge judge =
                    j == null ? null : new io.docrefinery.pipeline.digest.JevDigestJudge(j, correlation);
            if (judge != null && cached) {
                judge = io.docrefinery.pipeline.digest.CachedDigestCalls.judge(judge, cache, ai.jev().model(),
                        io.docrefinery.pipeline.digest.JevDigestJudge.QUESTIONS_VERSION);
            }
            return new io.docrefinery.pipeline.digest.DocumentDigester(llm, embedder::embedDocuments, judge,
                    settings.digestOptions());
        }, () -> settings.getBool("digest.enabled", null), clock,
                props.worker().summaryLease(), embedder.modelId(), ai.llm().model())
                // 檢索用的表格切塊可能只有結構；摘要改用含數值的完整表格（2026-11-08 實驗：不合格 13→3）
                .withInput((id, chunks) -> {
                    io.docrefinery.core.doc.UnifiedDoc doc = io.docrefinery.core.doc.UnifiedDocJson.read(
                            parsedDocuments.findById(id).orElseThrow().getContent());
                    java.util.List<io.docrefinery.storage.chunk.ChunkDigestStore.DigestChunk> full =
                            io.docrefinery.pipeline.digest.FullTableContent.apply(chunks, doc, settings.chunkerOptions());
                    // 圖片切塊附上圖表轉出的數據（圖表轉數據），摘要才看得到圖上的數值
                    full = io.docrefinery.pipeline.digest.FullTableContent.withCharts(full, tableFacts.chartTexts(id));
                    // 圖片只留含關鍵數據的（Jev 只看圖片切塊的文字；設定 digest.figure-filter／figure-threshold）
                    JevClient j = jev.getIfAvailable();
                    if (j == null || !settings.getBool("digest.figure-filter", null)) {
                        return full;
                    }
                    java.util.function.ToDoubleFunction<String> judge = io.docrefinery.pipeline.digest.FigureFilter.jev(j,
                            io.docrefinery.llm.audit.CorrelationIds.parsed(id));
                    if (settings.getBool("ai.result-cache", null)) {
                        judge = io.docrefinery.pipeline.digest.CachedDigestCalls.figure(judge, cache, ai.jev().model());
                    }
                    // 文字判斷不確定時看圖（圖片出境：使用者 2026-11-08 核可，設定 digest.figure-visual-fallback 可關）
                    java.util.function.Function<io.docrefinery.storage.chunk.ChunkDigestStore.DigestChunk, Double> visual =
                            null;
                    if (settings.getBool("digest.figure-visual-fallback", null)) {
                        java.util.Map<String, String> refs = new java.util.HashMap<>();
                        doc.pages().forEach(pg -> pg.blocks().forEach(b -> {
                            if (b instanceof io.docrefinery.core.doc.ImageBlock img && img.sourceRef() != null) {
                                refs.put(img.id(), img.sourceRef());
                            }
                        }));
                        visual = io.docrefinery.pipeline.digest.FigureFilter.jevVisual(j,
                                io.docrefinery.llm.audit.CorrelationIds.parsed(id),
                                c -> c.blockIds().stream().map(refs::get).filter(java.util.Objects::nonNull).findFirst()
                                        .flatMap(objects::get),
                                settings.getBool("ai.result-cache", null) ? cache : null, ai.jev().model());
                    }
                    return io.docrefinery.pipeline.digest.FigureFilter.apply(full, judge, visual,
                            new io.docrefinery.pipeline.digest.FigureFilter.Options(
                                    settings.getDouble("digest.figure-threshold", null),
                                    settings.getDouble("digest.figure-visual-low", null),
                                    settings.getDouble("digest.figure-visual-high", null)));
                });
    }

    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.llm.api-key:}'.isBlank() && !'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    io.docrefinery.api.index.DigestWorkerScheduler digestWorkerScheduler(io.docrefinery.api.index.DigestWorker worker,
            RuntimeSettings settings, DocrefineryProperties props) {
        return new io.docrefinery.api.index.DigestWorkerScheduler(worker,
                () -> props.worker().enabled() && settings.workerEnabled());
    }

    /** 背景建索引（只在有向量模型時建立）。 */
    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    IndexWorker indexWorker(DocumentChunkStore store, ParsedDocumentRepository documents, TextEmbedder embedder,
            RuntimeSettings settings, Clock clock, DocrefineryProperties props,
            io.docrefinery.storage.table.TableFactStore tableFacts) {
        // 切塊參數每次建索引時讀取（設定頁調整後，新建的索引套用）；圖片切塊附上圖表轉出的數據
        return new IndexWorker(store, documents,
                new ChunkIndexer(() -> new StructuralChunker(settings.chunkerOptions()), embedder, store)
                        .withCharts(tableFacts::chartTexts), clock,
                props.worker().indexLease());
    }

    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    IndexWorkerScheduler indexWorkerScheduler(IndexWorker worker, RuntimeSettings settings, DocrefineryProperties props) {
        return new IndexWorkerScheduler(worker, () -> props.worker().enabled() && settings.workerEnabled());
    }

    /** RAG 檢索流程（階段 2）：有向量模型才建立；Jev、LLM、重排模型可缺（缺時對應步驟回報無法使用）。 */
    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    io.docrefinery.pipeline.retrieval.RetrievalPipeline retrievalPipeline(DocrefineryProperties props,
            DocumentChunkStore chunks, io.docrefinery.storage.chunk.ChunkDigestStore digests,
            io.docrefinery.storage.table.TableFactStore tables, io.docrefinery.storage.table.FactQueryStore facts,
            io.docrefinery.storage.schema.ProjectSchemaStore schema,
            io.docrefinery.storage.project.ProjectTopicRepository topics,
            io.docrefinery.storage.summary.TopicSummaryStore topicSummaries, TextEmbedder embedder,
            ObjectProvider<LlmGateway> gateway, ObjectProvider<JevClient> jev,
            ObjectProvider<io.docrefinery.llm.rerank.VoyageReranker> reranker,
            io.docrefinery.storage.ai.AiResultCacheStore cacheStore, Clock clock, AiProperties ai,
            ParsedDocumentRepository parsedDocuments, RuntimeSettings settings) {
        return new io.docrefinery.pipeline.retrieval.RetrievalPipeline(new io.docrefinery.api.retrieval.StoreRetrievalPorts(
                props.tenant(), chunks, digests, tables, facts, schema, topics, topicSummaries, embedder,
                gateway.getIfAvailable(), jev.getIfAvailable(), reranker.getIfAvailable(), cacheStore, clock,
                ai.llm().model(), ai.jev().model()).withTables(parsedDocuments, settings::chunkerOptions)
                // 多文件路徑保留較多文件摘要，交給回答階段分批彙整
                .withMultiDocBudget(p -> settings.getInt("query.multi-doc-budget", p)));
    }

    /** 雙軌檢索（向量＋關鍵字）。 */
    @Bean
    @ConditionalOnExpression("!'${docrefinery.ai.voyage.api-key:}'.isBlank()")
    HybridSearch hybridSearch(TextEmbedder embedder, DocumentChunkStore store, RuntimeSettings settings) {
        return new HybridSearch(embedder, store, settings::searchCandidates);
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
