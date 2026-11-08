package io.docrefinery.api.retrieval;

import io.docrefinery.core.embedding.TextEmbedder;
import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import io.docrefinery.llm.rerank.VoyageReranker;
import io.docrefinery.pipeline.digest.CachedDigestCalls;
import io.docrefinery.pipeline.digest.DocumentDigester;
import io.docrefinery.pipeline.retrieval.RetrievalModels.Candidate;
import io.docrefinery.pipeline.retrieval.RetrievalModels.Context;
import io.docrefinery.pipeline.retrieval.RetrievalModels.DocRef;
import io.docrefinery.pipeline.retrieval.RetrievalOptions.Expansion;
import io.docrefinery.pipeline.retrieval.RetrievalPipeline;
import io.docrefinery.storage.ai.AiResultCacheStore;
import io.docrefinery.storage.chunk.ChunkDigestStore;
import io.docrefinery.storage.chunk.ChunkDigestStore.DigestChunk;
import io.docrefinery.storage.chunk.ChunkDigestStore.StoredDigest;
import io.docrefinery.storage.chunk.ChunkHit;
import io.docrefinery.storage.chunk.DocumentChunkStore;
import io.docrefinery.storage.chunk.SearchScope;
import io.docrefinery.storage.project.ProjectTopicRepository;
import io.docrefinery.storage.schema.ProjectSchemaStore;
import io.docrefinery.storage.summary.TopicSummaryStore;
import io.docrefinery.storage.table.FactQueryStore;
import io.docrefinery.storage.table.TableFactStore;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 檢索流程的正式實作：資料庫（切塊、摘要、表格、議題）、向量模型、Jev、Voyage 重排、LLM 抽詞。
 * Jev 判斷、LLM 抽詞走結果快取（評測時同一批問題反覆跑不重複計費）。所有出境呼叫都經稽核。
 * 範圍一律在 SQL 內限定專案（共用解析結果的其他專案文件不會混入）。
 */
public class StoreRetrievalPorts implements RetrievalPipeline.Ports {

    /** Jev 題目版本：題目文字一改就遞增，快取的舊判斷失效。 */
    static final String QUESTIONS_VERSION = "2";

    /**
     * 段落是否有助於回答（即使只回答一部分）。2026-11-08 實測：嚴格寫法（「回答所需的資料」）在多面向問題
     * （「113 年是多少、與 10 年前比較」）下，每段只答一部分，全部判成 0.02～0.46；改成「有助於回答其中一部分」後
     * 相關 0.99、只有表頭 0.64、無關 0.03。
     */
    private static final JevQuestion RELEVANT = new JevQuestion.Noul(
            "`passage` 是否提供了有助於回答 `question` 的資訊（即使只回答其中一部分）？",
            "段落含有與問題相關的數字、事實或說明，可用來回答問題的全部或一部分",
            "段落談的是其他主題，對回答問題沒有幫助");
    private static final JevQuestion EXPANSION = new JevQuestion.Choice(
            "要回答 `question`，需要提供給回答者多大範圍的文件內容？", Map.of(
                    "CHUNK", "問的是特定數字、定義或單一事實，精確段落就夠",
                    "SECTION", "需要一個主題的完整說明或一張表的上下文（例如某章節的分析、某項目的各組比較）",
                    "SUMMARY", "問的是整體概況、主要發現，或跨多份文件的比較與趨勢，摘要層級即可",
                    "DOCUMENT", "需要逐段細讀整份文件（例如完整列出所有項目、或依全文判斷）"));

    private final String tenant;
    private final DocumentChunkStore chunks;
    private final ChunkDigestStore digests;
    private final TableFactStore tables;
    private final FactQueryStore facts;
    private final ProjectSchemaStore schema;
    private final ProjectTopicRepository topics;
    private final TopicSummaryStore topicSummaries;
    private final TextEmbedder embedder;
    /** 以下可為 null（未設定金鑰）。 */
    private final LlmGateway gateway;
    private final JevClient jev;
    private final VoyageReranker reranker;
    private final CachedDigestCalls.Cache cache;
    private final String llmModel;
    private final String jevModel;
    /** 解析結果（表格補數值用）；可為 null。 */
    private io.docrefinery.storage.document.ParsedDocumentRepository parsedDocuments;
    /** 目前的切塊選項。 */
    private java.util.function.Supplier<io.docrefinery.pipeline.chunk.ChunkerOptions> chunkerOptions;

    /** 設定表格補數值的來源。 */
    public StoreRetrievalPorts withTables(io.docrefinery.storage.document.ParsedDocumentRepository parsedDocuments,
            java.util.function.Supplier<io.docrefinery.pipeline.chunk.ChunkerOptions> chunkerOptions) {
        this.parsedDocuments = parsedDocuments;
        this.chunkerOptions = chunkerOptions;
        return this;
    }
    private final tools.jackson.databind.json.JsonMapper json = tools.jackson.databind.json.JsonMapper.builder().build();

    public StoreRetrievalPorts(String tenant, DocumentChunkStore chunks, ChunkDigestStore digests, TableFactStore tables,
            FactQueryStore facts, ProjectSchemaStore schema, ProjectTopicRepository topics,
            TopicSummaryStore topicSummaries, TextEmbedder embedder, LlmGateway gateway, JevClient jev,
            VoyageReranker reranker, AiResultCacheStore cacheStore, Clock clock, String llmModel, String jevModel) {
        this.tenant = tenant;
        this.chunks = chunks;
        this.digests = digests;
        this.tables = tables;
        this.facts = facts;
        this.schema = schema;
        this.topics = topics;
        this.topicSummaries = topicSummaries;
        this.embedder = embedder;
        this.gateway = gateway;
        this.jev = jev;
        this.reranker = reranker;
        this.cache = cacheStore == null ? null : CachedDigestCalls.of(cacheStore, clock);
        this.llmModel = llmModel;
        this.jevModel = jevModel;
    }

    @Override
    public List<String> vocabulary(UUID projectId) {
        Set<String> out = new LinkedHashSet<>();
        facts.indicators(projectId, null, 5000).forEach(i -> {
            if (i.indicator() != null && !i.indicator().isBlank()) {
                out.add(i.indicator().strip());
            }
        });
        schema.dimensions(projectId).forEach(d -> d.values().forEach(v -> {
            out.add(v.value());
            out.addAll(v.synonyms());
        }));
        topics.findByProjectIdOrderByOrdinalAsc(projectId).forEach(t -> out.add(t.getName()));
        return out.stream().filter(s -> s != null && s.strip().length() >= 2).toList();
    }

    @Override
    public List<String> extractKeywords(String question, List<String> hints) {
        if (gateway == null) {
            return List.of();
        }
        String prompt = """
                請從下面的問題抽出用來檢索文件的關鍵字（指標名稱、統計項目、分類、地區、期間、專有名詞），每行一個，最多 8 個。
                不要解釋、不要編號。已知專案用語（若問題提到，請照這些寫法）：%s

                問題：%s""".formatted(String.join("、", hints), question);
        DocumentDigester.Summarize llm = (role, purpose, p) -> gateway.text(role, purpose, p, null);
        if (cache != null) {
            llm = CachedDigestCalls.llm(llm, cache, llmModel);
        }
        String out = llm.call(ModelRole.EXTRACTION, "retrieval-keywords", prompt);
        return out == null ? List.of() : Arrays.stream(out.split("\\R"))
                .map(l -> l.replaceFirst("^\\s*(?:[-•*]|\\d+[.、)）])\\s*", "").strip())
                .filter(l -> !l.isEmpty() && l.length() <= 30).limit(8).toList();
    }

    @Override
    public float[] embedQuery(String question) {
        return embedder.embedQuery(question);
    }

    @Override
    public List<Candidate> vectorChunks(UUID projectId, float[] query, int k) {
        return chunks.searchVector(SearchScope.project(tenant, projectId), query, k).stream()
                .map(h -> candidate(h, "vector", h.score())).toList();
    }

    @Override
    public List<Candidate> digestChunks(UUID projectId, float[] query, double minScore, int k) {
        List<Candidate> out = new ArrayList<>();
        Map<UUID, List<DigestChunk>> byParsed = new LinkedHashMap<>();
        for (ChunkDigestStore.DigestHit hit : digests.searchVector(tenant, projectId, query, k)) {
            if (hit.score() < minScore || out.size() >= k) {
                continue;
            }
            StoredDigest g = hit.digest();
            if (ChunkDigestStore.DOCUMENT.equals(g.level())) {
                // 文件摘要命中不帶出全文切塊（太多）；由擴展步驟決定是否用摘要
                continue;
            }
            Set<UUID> ids = new LinkedHashSet<>(g.chunkIds());
            byParsed.computeIfAbsent(g.documentId(), digests::chunks).stream().filter(c -> ids.contains(c.id()))
                    .forEach(c -> out.add(candidate(c, g.documentId(), hit.documentId(), hit.sourceName(), "digest",
                            hit.score())));
        }
        return out.size() > k ? out.subList(0, k) : out;
    }

    @Override
    public List<Candidate> keywordChunks(UUID projectId, String keyword, int k) {
        return chunks.searchKeyword(SearchScope.project(tenant, projectId), keyword, k).stream()
                .map(h -> candidate(h, "keyword", Double.NaN)).toList();
    }

    @Override
    public List<Candidate> withTableValues(List<Candidate> input) {
        List<Candidate> candidates = withChartValues(input);
        if (parsedDocuments == null || candidates.stream().noneMatch(c -> "TABLE".equals(c.kind()))) {
            return candidates;
        }
        // 依解析結果分組，各讀一次 UnifiedDoc，以含數值的選項重切後依 Block id 換回
        Map<UUID, Map<UUID, String>> full = new LinkedHashMap<>();
        candidates.stream().filter(c -> "TABLE".equals(c.kind())).map(Candidate::parsedId).distinct().forEach(pid -> {
            List<DigestChunk> tableChunks = candidates.stream()
                    .filter(c -> "TABLE".equals(c.kind()) && c.parsedId().equals(pid))
                    .map(c -> new DigestChunk(c.chunkId(), c.ordinal(), c.kind(), c.content(), c.headingPath(),
                            c.pageFrom(), c.pageTo(), c.blockIds()))
                    .toList();
            io.docrefinery.core.doc.UnifiedDoc doc = io.docrefinery.core.doc.UnifiedDocJson.read(
                    parsedDocuments.findById(pid).orElseThrow().getContent());
            Map<UUID, String> m = new LinkedHashMap<>();
            io.docrefinery.pipeline.digest.FullTableContent.apply(tableChunks, doc, chunkerOptions.get())
                    .forEach(c -> m.put(c.id(), c.content()));
            full.put(pid, m);
        });
        return candidates.stream().map(c -> {
            String content = "TABLE".equals(c.kind()) ? full.getOrDefault(c.parsedId(), Map.of()).get(c.chunkId()) : null;
            return content == null ? c : new Candidate(c.chunkId(), c.parsedId(), c.documentId(), c.sourceName(),
                    c.ordinal(), c.kind(), content, c.headingPath(), c.pageFrom(), c.pageTo(), c.blockIds(), c.tracks(),
                    c.vectorScore());
        }).toList();
    }

    /** 多文件路徑的 token 上限（設定 query.multi-doc-budget）；null 時沿用一般預算。 */
    private java.util.function.ToIntFunction<UUID> multiDocBudget;

    /** 設定多文件路徑的 token 上限。 */
    public StoreRetrievalPorts withMultiDocBudget(java.util.function.ToIntFunction<UUID> multiDocBudget) {
        this.multiDocBudget = multiDocBudget;
        return this;
    }

    @Override
    public int multiDocBudget(UUID projectId) {
        return multiDocBudget == null ? 0 : multiDocBudget.applyAsInt(projectId);
    }

    /** 圖片切塊附上圖表轉出的數據（圖表轉數據），重排與回答才看得到圖上的數值。 */
    private List<Candidate> withChartValues(List<Candidate> candidates) {
        if (tables == null || candidates.stream().noneMatch(c -> "IMAGE".equals(c.kind()))) {
            return candidates;
        }
        Map<UUID, Map<String, String>> charts = new LinkedHashMap<>();
        candidates.stream().filter(c -> "IMAGE".equals(c.kind())).map(Candidate::parsedId).distinct()
                .forEach(pid -> charts.put(pid, tables.chartTexts(pid)));
        return candidates.stream().map(c -> {
            if (!"IMAGE".equals(c.kind())) {
                return c;
            }
            DigestChunk d = new DigestChunk(c.chunkId(), c.ordinal(), c.kind(), c.content(), c.headingPath(),
                    c.pageFrom(), c.pageTo(), c.blockIds());
            String content = io.docrefinery.pipeline.digest.FullTableContent.withCharts(List.of(d),
                    charts.getOrDefault(c.parsedId(), Map.of())).getFirst().content();
            return content.equals(c.content()) ? c : new Candidate(c.chunkId(), c.parsedId(), c.documentId(),
                    c.sourceName(), c.ordinal(), c.kind(), content, c.headingPath(), c.pageFrom(), c.pageTo(),
                    c.blockIds(), c.tracks(), c.vectorScore());
        }).toList();
    }

    @Override
    public double jevRelevance(String question, String content) {
        if (jev == null) {
            throw new IllegalStateException("未設定 Jev 金鑰，無法以 Jev 篩選");
        }
        String key = AiResultCacheStore.key("jev", jevModel, "retrieval-relevance", QUESTIONS_VERSION, question, content);
        if (cache != null) {
            Optional<String> hit = cache.get(key);
            if (hit.isPresent()) {
                return Double.parseDouble(hit.get());
            }
        }
        double p = jev.ask("retrieval-relevance", Map.of("question", question, "passage", content),
                Map.of("relevant", RELEVANT), null).get("relevant") instanceof JevAnswer.Noul n ? n.probability() : 0;
        if (cache != null) {
            cache.put(key, "jev", jevModel, "retrieval-relevance", String.format(Locale.ROOT, "%s", p));
        }
        return p;
    }

    @Override
    public List<Double> rerank(String question, List<String> contents) {
        if (reranker == null) {
            throw new IllegalStateException("未設定重排模型（.env 的 RERANK_MODEL），無法以重排篩選");
        }
        return reranker.scores(question, contents, null);
    }

    @Override
    public Expansion judgeExpansion(String question) {
        if (jev == null) {
            return Expansion.CHUNK;
        }
        String key = AiResultCacheStore.key("jev", jevModel, "retrieval-expansion", QUESTIONS_VERSION, question);
        if (cache != null) {
            Optional<String> hit = cache.get(key);
            if (hit.isPresent()) {
                return Expansion.valueOf(hit.get());
            }
        }
        JevAnswer a = jev.ask("retrieval-expansion", Map.of("question", question), Map.of("scope", EXPANSION), null)
                .get("scope");
        Expansion e = a instanceof JevAnswer.Choice c ? Expansion.valueOf(c.choice()) : Expansion.CHUNK;
        if (cache != null) {
            cache.put(key, "jev", jevModel, "retrieval-expansion", e.name());
        }
        return e;
    }

    @Override
    public List<Candidate> sectionChunks(Candidate chunk) {
        Optional<StoredDigest> section = digests.sectionOf(chunk.chunkId());
        if (section.isEmpty()) {
            return List.of(chunk);
        }
        Set<UUID> ids = new LinkedHashSet<>(section.get().chunkIds());
        return digests.chunks(chunk.parsedId()).stream().filter(c -> ids.contains(c.id()))
                .map(c -> candidate(c, chunk.parsedId(), chunk.documentId(), chunk.sourceName(), "section", Double.NaN))
                .toList();
    }

    @Override
    public Optional<Context> sectionDigest(Candidate chunk) {
        return digests.sectionOf(chunk.chunkId()).map(g -> context("SECTION_DIGEST", g, chunk.documentId(),
                chunk.sourceName(), String.join(" > ", g.headingPath())));
    }

    @Override
    public Optional<Context> documentDigest(DocRef doc) {
        return digests.list(doc.parsedId()).stream().filter(g -> ChunkDigestStore.DOCUMENT.equals(g.level()))
                .findFirst().map(g -> context("DOCUMENT_DIGEST", g, doc.documentId(), doc.sourceName(),
                        doc.sourceName()));
    }

    @Override
    public List<Context> topicSummaries(DocRef doc) {
        return topicSummaries.forDocument(doc.documentId()).stream().map(t -> {
            String text = points(t.pointsJson());
            return new Context("TOPIC_SUMMARY", doc.documentId(), doc.sourceName(), 0, 0, t.topic(), text,
                    DocumentDigester.tokens(text));
        }).filter(c -> !c.text().isBlank()).toList();
    }

    @Override
    public List<Context> tableSummaries(Candidate tableChunk) {
        return tables.summariesForBlocks(tableChunk.documentId(), tableChunk.blockIds()).stream()
                .map(s -> new Context("TABLE_SUMMARY", tableChunk.documentId(), tableChunk.sourceName(), s.pageNo(),
                        s.pageNo(), s.title(), s.summaryJson(), DocumentDigester.tokens(s.summaryJson())))
                .toList();
    }

    @Override
    public List<Candidate> documentChunks(DocRef doc) {
        return digests.chunks(doc.parsedId()).stream()
                .map(c -> candidate(c, doc.parsedId(), doc.documentId(), doc.sourceName(), "document", Double.NaN))
                .toList();
    }

    /** 議題摘要的重點（JSON 陣列）轉成逐行文字。 */
    private String points(String pointsJson) {
        try {
            List<String> out = new ArrayList<>();
            json.readTree(pointsJson).forEach(p -> out.add("- " + p.path("text").asString("")));
            return String.join("\n", out);
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static Context context(String kind, StoredDigest g, UUID documentId, String sourceName, String label) {
        return new Context(kind, documentId, sourceName, g.pageFrom(), g.pageTo(), label, g.content(),
                g.tokenEstimate());
    }

    private static Candidate candidate(ChunkHit h, String track, double score) {
        return new Candidate(h.id(), h.parsedDocumentId(), h.documentId(), h.sourceName(), h.ordinal(), h.kind(),
                h.content(), h.headingPath(), h.pageFrom(), h.pageTo(), h.blockIds(), Set.of(track), score);
    }

    private static Candidate candidate(DigestChunk c, UUID parsedId, UUID documentId, String sourceName, String track,
            double score) {
        return new Candidate(c.id(), parsedId, documentId, sourceName, c.ordinal(), c.kind(), c.content(),
                c.headingPath(), c.pageFrom(), c.pageTo(), c.blockIds(), Set.of(track), score);
    }
}
