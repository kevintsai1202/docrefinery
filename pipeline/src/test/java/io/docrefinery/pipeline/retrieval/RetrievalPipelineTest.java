package io.docrefinery.pipeline.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.pipeline.retrieval.RetrievalModels.Candidate;
import io.docrefinery.pipeline.retrieval.RetrievalModels.Context;
import io.docrefinery.pipeline.retrieval.RetrievalModels.DocRef;
import io.docrefinery.pipeline.retrieval.RetrievalModels.Result;
import io.docrefinery.pipeline.retrieval.RetrievalModels.TraceStep;
import io.docrefinery.pipeline.retrieval.RetrievalOptions.Expansion;
import io.docrefinery.pipeline.retrieval.RetrievalOptions.Filter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 檢索流程：合併去重與軌道、向量門檻、篩選方式（Jev／重排＋Jev／重排）、擴展層級、超過預算降級、表格摘要附加、trace。
 */
class RetrievalPipelineTest {

    private static final UUID PROJECT = UUID.randomUUID();
    private static final UUID DOC = UUID.randomUUID();
    private static final UUID PARSED = UUID.randomUUID();

    private static Candidate c(int ordinal, String kind, String content, double score, String track) {
        return new Candidate(new UUID(0, ordinal), PARSED, DOC, "r.pdf", ordinal, kind, content, List.of("壹"), 1, 1,
                List.of("#/b/" + ordinal), Set.of(track), score);
    }

    /** 假的資料與外部呼叫：切塊 1（相關）、2（不相關）、3（表格，只由關鍵字命中）。 */
    private static class FakePorts implements RetrievalPipeline.Ports {
        final List<String> jevAsked = new ArrayList<>();
        final List<String> extracted = List.of("女性勞動參與", "未出現的詞");
        final String bigText;

        FakePorts(String bigText) {
            this.bigText = bigText;
        }

        @Override
        public List<String> vocabulary(UUID projectId) {
            return List.of("勞參率", "女性", "勞動參與率");
        }

        @Override
        public List<String> extractKeywords(String question, List<String> hints) {
            return extracted;
        }

        @Override
        public float[] embedQuery(String question) {
            return new float[] {1};
        }

        @Override
        public List<Candidate> vectorChunks(UUID projectId, float[] query, int k) {
            return List.of(c(1, "TEXT", "女性勞參率 51.95%", 0.6, "vector"), c(2, "TEXT", "無關內容", 0.3, "vector"));
        }

        @Override
        public List<Candidate> digestChunks(UUID projectId, float[] query, double minScore, int k) {
            return List.of(c(1, "TEXT", "女性勞參率 51.95%", 0.5, "digest"));
        }

        @Override
        public List<Candidate> keywordChunks(UUID projectId, String keyword, int k) {
            return keyword.equals("女性") ? List.of(c(3, "TABLE", "表1-2 勞動力參與率", Double.NaN, "keyword"))
                    : List.of();
        }

        @Override
        public List<Candidate> withTableValues(List<Candidate> candidates) {
            return candidates;
        }

        @Override
        public double jevRelevance(String question, String content) {
            jevAsked.add(content);
            return content.contains("無關") ? 0.1 : 0.9;
        }

        @Override
        public List<Double> rerank(String question, List<String> contents) {
            return contents.stream().map(s -> s.contains("表1-2") ? 0.2 : 0.8).toList();
        }

        @Override
        public Expansion judgeExpansion(String question) {
            return Expansion.DOCUMENT;
        }

        @Override
        public List<Candidate> sectionChunks(Candidate chunk) {
            return List.of(c(1, "TEXT", "女性勞參率 51.95%", 0.6, "x"), c(3, "TABLE", "表1-2 勞動力參與率", 0, "x"));
        }

        @Override
        public Optional<Context> sectionDigest(Candidate chunk) {
            return Optional.of(new Context("SECTION_DIGEST", DOC, "r.pdf", 1, 1, "壹", "章節摘要", 4));
        }

        @Override
        public Optional<Context> documentDigest(DocRef doc) {
            return Optional.of(new Context("DOCUMENT_DIGEST", DOC, "r.pdf", 1, 9, "r.pdf", "文件摘要", 4));
        }

        @Override
        public List<Context> topicSummaries(DocRef doc) {
            return List.of();
        }

        @Override
        public List<Context> tableSummaries(Candidate tableChunk) {
            return List.of(new Context("TABLE_SUMMARY", DOC, "r.pdf", 1, 1, "表1-2", "{\"title\":\"表1-2\"}", 8));
        }

        @Override
        public List<Candidate> documentChunks(DocRef doc) {
            return List.of(c(1, "TEXT", bigText, 0, "x"));
        }
    }

    private static RetrievalOptions options(Filter filter, Expansion expansion, int budget) {
        return new RetrievalOptions(true, true, 0.35, 100, filter, 0.5, 0.5, 10, expansion, budget);
    }

    @Test
    void mergesTracksFiltersWithJevAndKeepsTrace() {
        FakePorts ports = new FakePorts("全文");
        Result r = new RetrievalPipeline(ports).retrieve(PROJECT, "女性勞參率是多少？",
                options(Filter.JEV, Expansion.CHUNK, 10_000));

        // 詞彙命中「女性」「勞參率」；LLM 的「女性勞動參與」正規化為包含它的詞彙
        assertThat(r.keywords()).contains("勞參率", "女性");
        // 切塊 2 向量 0.3 < 0.35 不進候選；切塊 1 兩條軌道命中合併；表格只由關鍵字命中
        assertThat(ports.jevAsked).containsExactlyInAnyOrder("女性勞參率 51.95%", "表1-2 勞動力參與率");
        assertThat(r.hits()).extracting(s -> s.candidate().ordinal()).containsExactlyInAnyOrder(1, 3);
        assertThat(r.hits().stream().filter(s -> s.candidate().ordinal() == 1).findFirst().orElseThrow()
                .candidate().tracks()).containsExactlyInAnyOrder("vector", "digest");
        // 表格命中一律附表格摘要
        assertThat(r.contexts()).extracting(Context::kind).contains("CHUNK", "TABLE_SUMMARY");
        assertThat(r.trace()).extracting(TraceStep::step)
                .containsSubsequence("keywords", "vector", "digest", "keyword", "merge", "jev", "expansion", "context");
    }

    @Test
    void rerankThenJevKeepsTopAndRerankOnlySkipsJev() {
        FakePorts ports = new FakePorts("全文");
        Result r = new RetrievalPipeline(ports).retrieve(PROJECT, "女性勞參率", options(Filter.RERANK_JEV,
                Expansion.CHUNK, 10_000));
        // 表格重排 0.2 < 0.5，不送 Jev
        assertThat(ports.jevAsked).containsExactly("女性勞參率 51.95%");
        assertThat(r.hits()).singleElement().satisfies(s -> {
            assertThat(s.rerankScore()).isEqualTo(0.8);
            assertThat(s.jevScore()).isEqualTo(0.9);
        });

        FakePorts only = new FakePorts("全文");
        new RetrievalPipeline(only).retrieve(PROJECT, "女性勞參率", options(Filter.RERANK, Expansion.CHUNK, 10_000));
        assertThat(only.jevAsked).isEmpty();
    }

    @Test
    void autoExpansionDegradesWhenOverBudget() {
        FakePorts ports = new FakePorts("字".repeat(5000));
        Result r = new RetrievalPipeline(ports).retrieve(PROJECT, "十年趨勢", options(Filter.NONE, Expansion.AUTO, 300));

        // Jev 判斷要全文 → 超過預算降為章節 → 仍可容納
        assertThat(r.expansion()).isEqualTo(Expansion.SECTION);
        assertThat(r.totalTokens()).isLessThanOrEqualTo(300);
        assertThat(r.trace()).anySatisfy(t -> assertThat(t.note()).contains("DOCUMENT → SECTION"));
    }

    @Test
    void summaryExpansionUsesDigests() {
        Result r = new RetrievalPipeline(new FakePorts("全文")).retrieve(PROJECT, "概況",
                options(Filter.NONE, Expansion.SUMMARY, 10_000));

        assertThat(r.contexts()).extracting(Context::kind).startsWith("DOCUMENT_DIGEST").contains("SECTION_DIGEST");
        assertThat(r.contexts().stream().filter(c -> c.kind().equals("SECTION_DIGEST")).count()).isEqualTo(1);
    }

    @Test
    void normalizesKeywordToVocabulary() {
        assertThat(RetrievalPipeline.normalize("女性勞動參與率變化", List.of("勞動參與率", "女性"))).isEqualTo("勞動參與率");
        assertThat(RetrievalPipeline.normalize("房價", List.of("勞參率"))).isEqualTo("房價");
        assertThat(Map.of()).isEmpty();
    }

    /** 重排後相關段落分布的文件數超過門檻：改走多文件路徑，給各文件摘要、不逐段 Jev。 */
    @Test
    void manyRelevantDocumentsRouteToDocumentDigests() {
        FakePorts ports = new FakePorts("全文") {
            @Override
            public List<Candidate> vectorChunks(UUID projectId, float[] query, int k) {
                List<Candidate> out = new ArrayList<>();
                for (int i = 0; i < 5; i++) {
                    UUID doc = new UUID(1, i);
                    out.add(new Candidate(new UUID(2, i), new UUID(3, i), doc, "y" + i + ".pdf", i, "TEXT",
                            "第 " + i + " 年勞參率", List.of(), 1, 1, List.of(), Set.of("vector"), 0.6));
                }
                return out;
            }

            @Override
            public Optional<Context> documentDigest(DocRef doc) {
                return Optional.of(new Context("DOCUMENT_DIGEST", doc.documentId(), doc.sourceName(), 1, 1,
                        doc.sourceName(), "摘要", 2));
            }
        };
        RetrievalOptions o = new RetrievalOptions(false, false, 0.35, 300, Filter.RERANK_JEV, 0.3, 0.3, 15,
                Expansion.SUMMARY, 10_000, 10, 3);

        Result r = new RetrievalPipeline(ports).retrieve(PROJECT, "近五年勞參率趨勢", o);

        assertThat(r.contexts()).extracting(Context::kind).containsOnly("DOCUMENT_DIGEST").hasSize(5);
        assertThat(ports.jevAsked).isEmpty();
        assertThat(r.trace()).extracting(TraceStep::step).contains("route-check", "route");

        // 相關文件多但是單一事實題（CHUNK）：不走多文件路徑
        Result single = new RetrievalPipeline(ports).retrieve(PROJECT, "第 3 年勞參率是多少",
                new RetrievalOptions(false, false, 0.35, 300, Filter.RERANK_JEV, 0.3, 0.3, 15, Expansion.CHUNK,
                        10_000, 10, 3));
        assertThat(single.trace()).extracting(TraceStep::step).doesNotContain("route");
    }
}
