package io.docrefinery.pipeline.classify;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.core.profile.TopicDefinition;
import io.docrefinery.llm.audit.AuditSettings;
import io.docrefinery.llm.audit.Maskers;
import io.docrefinery.llm.audit.RetryPolicy;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevSettings;
import io.docrefinery.pipeline.chunk.Chunk;
import io.docrefinery.pipeline.chunk.ChunkerOptions;
import io.docrefinery.pipeline.chunk.StructuralChunker;
import io.docrefinery.storage.chunk.ChunkTopicRow;
import io.docrefinery.storage.chunk.StoredChunk;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.web.client.RestClient;

/**
 * 真實 Jev 歸類真實切塊（勞動統計 p16-17）到政府統計的 12 個預設議題＋「其他」，印出信心值，
 * 用來校準待審門檻（會產生費用，以 TYPESAFE_API_KEY 閘控）。
 */
class ChunkClassifierLiveTest {

    /** 與 profiles/gov-statistics.yaml 的 seedTopics 相同。 */
    private static final List<TopicDefinition> GOV_TOPICS = List.of(
            new TopicDefinition("就業與勞動", "勞動力參與、失業率、非典型就業、薪資與工時"),
            new TopicDefinition("人口與家庭", "人口結構、出生與死亡、婚姻、戶數、高齡化"),
            new TopicDefinition("長期照顧", "長照服務、據點、照顧人力、失能人口"),
            new TopicDefinition("社會福利", "社會救助、身心障礙、兒少與婦女福利、津貼"),
            new TopicDefinition("醫療衛生", "醫療資源、疾病、健保、公共衛生"),
            new TopicDefinition("教育", "學生數、學校、師資、教育經費"),
            new TopicDefinition("交通", "道路、捷運、公車、交通事故、運輸量"),
            new TopicDefinition("經濟與產業", "產值、物價、所得、產業結構、工商登記"),
            new TopicDefinition("財政", "歲入歲出、稅收、預算、債務"),
            new TopicDefinition("住宅與土地", "房價、住宅存量、社會住宅、土地使用"),
            new TopicDefinition("環境", "空氣品質、廢棄物、用水、能源"),
            new TopicDefinition("治安與公共安全", "犯罪、火災、災害、消防"));

    @Test
    @EnabledIfEnvironmentVariable(named = "TYPESAFE_API_KEY", matches = ".+")
    void classifiesRealChunks() throws IOException {
        UnifiedDoc doc;
        try (InputStream in = getClass().getResourceAsStream("/fixtures/p16-17-unifieddoc.json")) {
            doc = UnifiedDocJson.read(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        List<StoredChunk> chunks = new StructuralChunker(ChunkerOptions.defaults()).chunk(doc).chunks().stream()
                .map(ChunkClassifierLiveTest::stored).toList();
        JevClient jev = new JevClient(RestClient.create(), new JevSettings("https://api.typesafe.ai",
                System.getenv("TYPESAFE_API_KEY"), "jev-1.14.0", 4), r -> { }, Maskers.taiwanNationalId(),
                new AuditSettings("live-test", false), RetryPolicy.of(3, Duration.ofSeconds(1)));

        List<ChunkTopicRow> rows = new ChunkClassifier(jev, 0.6, 2000).classify(UUID.randomUUID(), chunks, GOV_TOPICS);

        for (int i = 0; i < rows.size(); i++) {
            ChunkTopicRow r = rows.get(i);
            String head = chunks.get(i).content().replace('\n', ' ');
            System.out.printf("切塊 %d [%s] → %s confidence=%.3f review=%s｜%s%n", i, chunks.get(i).kind(), r.topic(),
                    r.confidence(), r.needsReview(), head.substring(0, Math.min(40, head.length())));
        }
        // 樣本是勞動統計：至少一半切塊應歸到「就業與勞動」
        assertThat(rows.stream().filter(r -> r.topic().equals("就業與勞動")).count())
                .isGreaterThanOrEqualTo((rows.size() + 1) / 2);
    }

    private static StoredChunk stored(Chunk c) {
        return new StoredChunk(UUID.randomUUID(), c.ordinal(), c.kind().name(), c.content(), c.headingPath(),
                c.pageFrom());
    }
}
