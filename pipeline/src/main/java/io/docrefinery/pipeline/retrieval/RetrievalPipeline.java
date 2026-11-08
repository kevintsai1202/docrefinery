package io.docrefinery.pipeline.retrieval;

import io.docrefinery.pipeline.digest.DocumentDigester;
import io.docrefinery.pipeline.retrieval.RetrievalModels.Candidate;
import io.docrefinery.pipeline.retrieval.RetrievalModels.Context;
import io.docrefinery.pipeline.retrieval.RetrievalModels.DocRef;
import io.docrefinery.pipeline.retrieval.RetrievalModels.Result;
import io.docrefinery.pipeline.retrieval.RetrievalModels.Scored;
import io.docrefinery.pipeline.retrieval.RetrievalModels.TraceStep;
import io.docrefinery.pipeline.retrieval.RetrievalOptions.Expansion;
import io.docrefinery.pipeline.retrieval.RetrievalOptions.Filter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;

/**
 * RAG 檢索流程（階段 2）：關鍵字 → 混合檢索（向量、摘要向量、關鍵字，合併去重）→ 篩選（Jev／重排）
 * → 擴展（切塊／章節／摘要／全文）→ token 預算（超過時降級）。每一步寫一筆 {@link TraceStep}。
 *
 * <p>依賴都經 {@link Ports}（資料庫與外部呼叫），步驟邏輯可單元測試；之後 Embabel 把每一步包成 action。
 */
public class RetrievalPipeline {

    /** 資料與外部呼叫的介面（正式環境由 api 以 store、Jev、Voyage 實作）。 */
    public interface Ports {
        /** 專案詞彙（指標名稱、維度值與同義詞、議題名稱）。 */
        List<String> vocabulary(UUID projectId);

        /** LLM 從問題抽關鍵字（一行一個）。 */
        List<String> extractKeywords(String question, List<String> vocabularyHints);

        /** 查詢向量。 */
        float[] embedQuery(String question);

        /** 切塊向量檢索（專案範圍；依相似度由高到低，最多 k 筆）。 */
        List<Candidate> vectorChunks(UUID projectId, float[] query, int k);

        /** 摘要向量檢索：命中的摘要帶出其涵蓋的切塊（分數為摘要的相似度）。 */
        List<Candidate> digestChunks(UUID projectId, float[] query, double minScore, int k);

        /** 關鍵字檢索（內容包含關鍵字）。 */
        List<Candidate> keywordChunks(UUID projectId, String keyword, int k);

        /**
         * 表格切塊換成含數值的完整表格（檢索切塊為了向量品質只放結構；篩選與回答需要數值）。其他切塊原樣。
         * 2026-11-08 評測：答不到的題目答案全在表格數值裡。
         */
        List<Candidate> withTableValues(List<Candidate> candidates);

        /** Jev：切塊是否含回答問題所需資料（機率）。 */
        double jevRelevance(String question, String content);

        /** 重排分數（與輸入順序一致）；沒有重排模型時丟出 IllegalStateException。 */
        List<Double> rerank(String question, List<String> contents);

        /** Jev 判斷擴展層級（CHUNK／SECTION／SUMMARY／DOCUMENT）。 */
        Expansion judgeExpansion(String question);

        /** 切塊所屬章節的所有切塊（依序號）；沒有章節摘要時只回該切塊。 */
        List<Candidate> sectionChunks(Candidate chunk);

        /** 章節摘要（label＝章節標題）。 */
        Optional<Context> sectionDigest(Candidate chunk);

        /** 文件摘要。 */
        Optional<Context> documentDigest(DocRef doc);

        /**
         * 多文件路徑的 token 上限（文件摘要全部交給回答階段分批彙整）；不大於一般預算時沿用一般預算。
         */
        default int multiDocBudget(UUID projectId) {
            return 0;
        }

        /** 文件的議題摘要（專案專屬）。 */
        List<Context> topicSummaries(DocRef doc);

        /** 表格切塊對應的表格摘要（JSON 與重點）。 */
        List<Context> tableSummaries(Candidate tableChunk);

        /** 文件全文（所有切塊，依序號）。 */
        List<Candidate> documentChunks(DocRef doc);
    }

    /** Jev 平行判斷的同時數。 */
    private static final int JEV_CONCURRENCY = 8;

    private final Ports ports;

    public RetrievalPipeline(Ports ports) {
        this.ports = ports;
    }

    /** 執行一次檢索。 */
    public Result retrieve(UUID projectId, String question, RetrievalOptions o) {
        List<TraceStep> trace = new ArrayList<>();

        // 1. 關鍵字：問題原文直接命中的專案詞彙＋（選用）LLM 抽詞後對照詞彙
        long t0 = System.nanoTime();
        List<String> vocabulary = ports.vocabulary(projectId);
        Set<String> keywords = new LinkedHashSet<>();
        vocabulary.stream().filter(v -> v.length() >= 2 && question.contains(v)).forEach(keywords::add);
        int fromVocabulary = keywords.size();
        if (o.keywords()) {
            for (String k : ports.extractKeywords(question, List.copyOf(keywords))) {
                String kw = k.strip();
                if (kw.length() >= 2) {
                    keywords.add(normalize(kw, vocabulary));
                }
            }
        }
        trace.add(step("keywords", vocabulary.size(), keywords.size(), 0, t0,
                "詞彙直接命中 " + fromVocabulary + "；" + String.join("、", keywords)));

        // 2. 混合檢索：向量、摘要向量、關鍵字，合併去重
        Map<UUID, Candidate> merged = new LinkedHashMap<>();
        t0 = System.nanoTime();
        float[] vector = ports.embedQuery(question);
        List<Candidate> vec = ports.vectorChunks(projectId, vector, o.maxCandidates()).stream()
                .filter(c -> c.vectorScore() >= o.vectorMinScore()).toList();
        vec.forEach(c -> merge(merged, c));
        trace.add(step("vector", o.maxCandidates(), vec.size(), 0, t0, "相似度 ≥ " + o.vectorMinScore()));
        if (o.useDigests()) {
            t0 = System.nanoTime();
            List<Candidate> dig = ports.digestChunks(projectId, vector, o.vectorMinScore(), o.maxCandidates());
            dig.forEach(c -> merge(merged, c));
            trace.add(step("digest", o.maxCandidates(), dig.size(), 0, t0, "章節／文件摘要命中帶出的切塊"));
        }
        t0 = System.nanoTime();
        int kwHits = 0;
        for (String kw : keywords) {
            List<Candidate> hits = ports.keywordChunks(projectId, kw, o.maxCandidates());
            kwHits += hits.size();
            hits.forEach(c -> merge(merged, c));
        }
        trace.add(step("keyword", keywords.size(), kwHits, 0, t0, "關鍵字命中（含重複）"));
        List<Candidate> candidates = new ArrayList<>(merged.values());
        candidates.sort(Comparator.comparingDouble((Candidate c) -> -nanToZero(c.vectorScore())));
        // 每份文件最多 perDocument 段（多文件時每份都涵蓋得到），再套總上限
        Map<UUID, Integer> perDoc = new LinkedHashMap<>();
        candidates = new ArrayList<>(candidates.stream()
                .filter(c -> perDoc.merge(c.documentId(), 1, Integer::sum) <= o.perDocument()).toList());
        if (candidates.size() > o.maxCandidates()) {
            candidates = new ArrayList<>(candidates.subList(0, o.maxCandidates()));
        }
        long documents = candidates.stream().map(Candidate::documentId).distinct().count();
        trace.add(new TraceStep("merge", vec.size() + kwHits, candidates.size(), tokens(candidates), 0,
                "去重後 " + documents + " 份文件（每份最多 " + (o.perDocument() == Integer.MAX_VALUE ? "不限"
                        : o.perDocument()) + " 段，總上限 " + o.maxCandidates() + "）"));

        // 表格切塊補上數值（篩選與回答都要看得到數字）
        t0 = System.nanoTime();
        int tablesBefore = (int) candidates.stream().filter(c -> "TABLE".equals(c.kind())).count();
        candidates = ports.withTableValues(candidates);
        trace.add(step("table-values", tablesBefore, tablesBefore, tokens(candidates), t0, "表格切塊換成含數值的內容"));

        // 重排（便宜，一次送全部）：用來判斷路徑，也供之後篩選沿用
        Map<UUID, Double> rerankScores = null;
        long relevantDocs = documents;
        if ((o.filter() == Filter.RERANK || o.filter() == Filter.RERANK_JEV) && !candidates.isEmpty()) {
            t0 = System.nanoTime();
            List<Double> s = ports.rerank(question, candidates.stream().map(Candidate::content).toList());
            rerankScores = new LinkedHashMap<>();
            for (int i = 0; i < candidates.size(); i++) {
                rerankScores.put(candidates.get(i).chunkId(), s.get(i));
            }
            Map<UUID, Double> rs = rerankScores;
            relevantDocs = candidates.stream().filter(c -> rs.get(c.chunkId()) >= o.rerankThreshold())
                    .map(Candidate::documentId).distinct().count();
            trace.add(step("route-check", (int) documents, (int) relevantDocs, 0, t0,
                    "重排分數 ≥ " + o.rerankThreshold() + " 的段落分布在 " + relevantDocs + " 份文件（多文件門檻 "
                            + (o.multiDocThreshold() == Integer.MAX_VALUE ? "不切換" : o.multiDocThreshold()) + "）"));
        }

        // 問題類型（擴展層級）先判斷：多文件路徑要同時符合「相關文件多」與「概覽／趨勢題」
        Expansion level = null;
        if (relevantDocs > o.multiDocThreshold()) {
            t0 = System.nanoTime();
            level = o.expansion() == Expansion.AUTO ? ports.judgeExpansion(question) : o.expansion();
            trace.add(step("question-type", 1, 1, 0, t0, "相關文件多，判斷問題類型：" + level));
        }
        // 相關文件多且是概覽／趨勢題：多文件路徑——不逐段篩選，給每份相關文件的文件摘要
        if (relevantDocs > o.multiDocThreshold() && (level == Expansion.SUMMARY || level == Expansion.DOCUMENT)) {
            if (rerankScores != null) {
                Map<UUID, Double> rs = rerankScores;
                candidates = candidates.stream().filter(c -> rs.get(c.chunkId()) >= o.rerankThreshold()).toList();
            }
            t0 = System.nanoTime();
            List<Scored> all = candidates.stream().map(c -> new Scored(c, Double.NaN, Double.NaN)).toList();
            List<Context> contexts = new ArrayList<>();
            Map<UUID, DocRef> docs = new LinkedHashMap<>();
            candidates.forEach(c -> docs.putIfAbsent(c.documentId(), new DocRef(c.documentId(), c.parsedId(), c.sourceName())));
            for (DocRef d : docs.values()) {
                ports.documentDigest(d).ifPresent(contexts::add);
            }
            int total = contexts.stream().mapToInt(Context::tokens).sum();
            trace.add(step("route", candidates.size(), contexts.size(), total, t0, "相關文件 " + relevantDocs
                    + " 份 > " + o.multiDocThreshold() + "，改走多文件路徑：各文件摘要（不逐段篩選）"));
            // 多文件路徑的上限較大：超過一般預算的部分由回答階段分批彙整
            int cap = Math.max(o.tokenBudget(), ports.multiDocBudget(projectId));
            if (total > cap) {
                List<Context> fit = new ArrayList<>();
                int sum = 0;
                for (Context c : contexts) {
                    if (sum + c.tokens() > cap) {
                        break;
                    }
                    fit.add(c);
                    sum += c.tokens();
                }
                trace.add(new TraceStep("budget", contexts.size(), fit.size(), sum, 0,
                        "文件摘要超過多文件上限，截斷到 " + cap));
                contexts = fit;
                total = sum;
            }
            trace.add(new TraceStep("context", all.size(), contexts.size(), total, 0, "送 LLM 的內容（MULTI_DOCUMENT）"));
            return new Result(question, List.copyOf(keywords), all, Expansion.SUMMARY, contexts, total, trace);
        }

        // 3. 篩選
        List<Scored> kept = filter(question, candidates, o, trace, rerankScores);

        // 4. 擴展＋5. 預算
        t0 = System.nanoTime();
        if (level == null) {
            level = o.expansion() == Expansion.AUTO ? ports.judgeExpansion(question) : o.expansion();
        }
        trace.add(step("expansion", kept.size(), kept.size(), 0, t0,
                (o.expansion() == Expansion.AUTO ? "Jev 判斷：" : "指定：") + level));
        List<Context> contexts = expand(kept, level);
        int total = contexts.stream().mapToInt(Context::tokens).sum();
        Expansion used = level;
        while (total > o.tokenBudget() && used != Expansion.SUMMARY && used != Expansion.CHUNK) {
            Expansion next = used == Expansion.DOCUMENT ? Expansion.SECTION : Expansion.SUMMARY;
            trace.add(new TraceStep("budget", total, o.tokenBudget(), total, 0,
                    "超過預算，" + used + " → " + next));
            used = next;
            contexts = expand(kept, used);
            total = contexts.stream().mapToInt(Context::tokens).sum();
        }
        if (total > o.tokenBudget()) {
            // 仍超過：依序保留到預算內（摘要在前、相關度高的在前）
            List<Context> fit = new ArrayList<>();
            int sum = 0;
            for (Context c : contexts) {
                if (sum + c.tokens() > o.tokenBudget()) {
                    break;
                }
                fit.add(c);
                sum += c.tokens();
            }
            trace.add(new TraceStep("budget", contexts.size(), fit.size(), sum, 0, "仍超過預算，截斷到 " + o.tokenBudget()));
            contexts = fit;
            total = sum;
        }
        trace.add(new TraceStep("context", kept.size(), contexts.size(), total, 0, "送 LLM 的內容（" + used + "）"));
        return new Result(question, List.copyOf(keywords), kept, used, contexts, total, trace);
    }

    /** 篩選：依選項以 Jev、重排或兩者。 */
    private List<Scored> filter(String question, List<Candidate> candidates, RetrievalOptions o,
            List<TraceStep> trace, Map<UUID, Double> precomputedRerank) {
        List<Scored> scored = candidates.stream().map(c -> new Scored(c, Double.NaN, Double.NaN)).toList();
        if (o.filter() == Filter.NONE || candidates.isEmpty()) {
            return scored;
        }
        long t0 = System.nanoTime();
        if (o.filter() == Filter.RERANK || o.filter() == Filter.RERANK_JEV) {
            // 路徑判斷時已重排過就沿用（同一批含數值的內容）
            List<Double> s = precomputedRerank != null
                    ? candidates.stream().map(c -> precomputedRerank.getOrDefault(c.chunkId(), 0.0)).toList()
                    : ports.rerank(question, candidates.stream().map(Candidate::content).toList());
            List<Scored> ranked = new ArrayList<>();
            for (int i = 0; i < candidates.size(); i++) {
                ranked.add(new Scored(candidates.get(i), s.get(i), Double.NaN));
            }
            ranked.sort(Comparator.comparingDouble((Scored x) -> -x.rerankScore()));
            scored = ranked.stream().filter(x -> x.rerankScore() >= o.rerankThreshold())
                    .limit(o.filter() == Filter.RERANK_JEV ? o.rerankKeep() : Integer.MAX_VALUE).toList();
            trace.add(step("rerank", candidates.size(), scored.size(), 0, t0, "分數 ≥ " + o.rerankThreshold()
                    + (o.filter() == Filter.RERANK_JEV ? "，最多 " + o.rerankKeep() + " 筆送 Jev" : "")));
        }
        if (o.filter() == Filter.JEV || o.filter() == Filter.RERANK_JEV) {
            t0 = System.nanoTime();
            List<Scored> in = scored;
            List<Double> p = parallel(in.stream().map(x -> x.candidate().content()).toList(),
                    content -> ports.jevRelevance(question, content));
            List<Scored> out = new ArrayList<>();
            for (int i = 0; i < in.size(); i++) {
                Scored x = in.get(i);
                if (p.get(i) >= o.jevThreshold()) {
                    out.add(new Scored(x.candidate(), x.rerankScore(), p.get(i)));
                }
            }
            out.sort(Comparator.comparingDouble((Scored x) -> -x.jevScore()));
            trace.add(step("jev", in.size(), out.size(), tokens(out.stream().map(Scored::candidate).toList()), t0,
                    "機率 ≥ " + o.jevThreshold()));
            scored = out;
        }
        return scored;
    }

    /** 依擴展層級組出送 LLM 的內容；表格切塊一律附表格摘要。 */
    List<Context> expand(List<Scored> kept, Expansion level) {
        List<Context> out = new ArrayList<>();
        Map<UUID, DocRef> docs = new LinkedHashMap<>();
        kept.forEach(s -> docs.putIfAbsent(s.candidate().documentId(),
                new DocRef(s.candidate().documentId(), s.candidate().parsedId(), s.candidate().sourceName())));
        switch (level) {
            case CHUNK, AUTO -> kept.forEach(s -> out.add(chunkContext("CHUNK", s.candidate())));
            case SECTION -> {
                Set<UUID> seen = new LinkedHashSet<>();
                for (Scored s : kept) {
                    if (seen.contains(s.candidate().chunkId())) {
                        continue;
                    }
                    List<Candidate> section = ports.sectionChunks(s.candidate());
                    section.forEach(c -> seen.add(c.chunkId()));
                    String text = String.join("\n\n", section.stream().map(Candidate::content).toList());
                    out.add(new Context("SECTION", s.candidate().documentId(), s.candidate().sourceName(),
                            section.stream().mapToInt(Candidate::pageFrom).min().orElse(s.candidate().pageFrom()),
                            section.stream().mapToInt(Candidate::pageTo).max().orElse(s.candidate().pageTo()),
                            String.join(" > ", s.candidate().headingPath()), text, DocumentDigester.tokens(text)));
                }
            }
            case SUMMARY -> {
                docs.values().forEach(d -> {
                    ports.documentDigest(d).ifPresent(out::add);
                    out.addAll(ports.topicSummaries(d));
                });
                Set<String> sections = new LinkedHashSet<>();
                for (Scored s : kept) {
                    ports.sectionDigest(s.candidate()).filter(c -> sections.add(c.documentId() + c.label()))
                            .ifPresent(out::add);
                }
            }
            case DOCUMENT -> docs.values().forEach(d -> {
                List<Candidate> all = ports.documentChunks(d);
                String text = String.join("\n\n", all.stream().map(Candidate::content).toList());
                out.add(new Context("DOCUMENT", d.documentId(), d.sourceName(),
                        all.stream().mapToInt(Candidate::pageFrom).min().orElse(1),
                        all.stream().mapToInt(Candidate::pageTo).max().orElse(1), d.sourceName(), text,
                        DocumentDigester.tokens(text)));
            });
            default -> throw new IllegalStateException(level.name());
        }
        Set<String> tables = new LinkedHashSet<>();
        kept.stream().filter(s -> "TABLE".equals(s.candidate().kind()))
                .flatMap(s -> ports.tableSummaries(s.candidate()).stream())
                .filter(c -> tables.add(c.documentId() + c.label())).forEach(out::add);
        return out;
    }

    private static Context chunkContext(String kind, Candidate c) {
        return new Context(kind, c.documentId(), c.sourceName(), c.pageFrom(), c.pageTo(),
                String.join(" > ", c.headingPath()), c.content(), DocumentDigester.tokens(c.content()), c.chunkId(),
                c.kind(), c.blockIds() == null ? List.of() : c.blockIds());
    }

    /** 合併：同一切塊在不同軌道命中時合併軌道、取較高的向量分數。 */
    private static void merge(Map<UUID, Candidate> merged, Candidate c) {
        merged.merge(c.chunkId(), c, (a, b) -> {
            Set<String> tracks = new LinkedHashSet<>(a.tracks());
            tracks.addAll(b.tracks());
            double score = Math.max(nanToZero(a.vectorScore()), nanToZero(b.vectorScore()));
            return new Candidate(a.chunkId(), a.parsedId(), a.documentId(), a.sourceName(), a.ordinal(), a.kind(),
                    a.content(), a.headingPath(), a.pageFrom(), a.pageTo(), a.blockIds(), tracks,
                    Double.isNaN(a.vectorScore()) && Double.isNaN(b.vectorScore()) ? Double.NaN : score);
        });
    }

    /** LLM 抽出的詞若是某個專案詞彙的一部分（或包含它），換成該詞彙；否則原樣。 */
    static String normalize(String keyword, List<String> vocabulary) {
        String k = keyword.toLowerCase(Locale.ROOT);
        return vocabulary.stream().filter(v -> v.equalsIgnoreCase(keyword)).findFirst()
                .or(() -> vocabulary.stream().filter(v -> v.length() >= 2 && k.contains(v.toLowerCase(Locale.ROOT)))
                        .max(Comparator.comparingInt(String::length)))
                .orElse(keyword);
    }

    private static double nanToZero(double d) {
        return Double.isNaN(d) ? 0 : d;
    }

    private static int tokens(List<Candidate> cs) {
        return cs.stream().mapToInt(c -> DocumentDigester.tokens(c.content())).sum();
    }

    private static TraceStep step(String name, int in, int out, int tokens, long startNanos, String note) {
        return new TraceStep(name, in, out, tokens, (System.nanoTime() - startNanos) / 1_000_000, note);
    }

    /** 平行計算（同時最多 JEV_CONCURRENCY 個）。 */
    private static List<Double> parallel(List<String> inputs, java.util.function.ToDoubleFunction<String> f) {
        Semaphore permits = new Semaphore(JEV_CONCURRENCY);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Double>> futures = new ArrayList<>();
            for (String in : inputs) {
                futures.add(pool.submit(() -> {
                    permits.acquire();
                    try {
                        return f.applyAsDouble(in);
                    } finally {
                        permits.release();
                    }
                }));
            }
            List<Double> out = new ArrayList<>();
            for (Future<Double> fu : futures) {
                out.add(fu.get());
            }
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("篩選被中斷", e);
        } catch (ExecutionException e) {
            throw e.getCause() instanceof RuntimeException re ? re : new IllegalStateException(e.getCause());
        }
    }
}
