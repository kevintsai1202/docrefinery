package io.docrefinery.pipeline.digest;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.storage.chunk.ChunkDigestStore.DigestChunk;
import io.docrefinery.storage.chunk.ChunkDigestStore.DigestRow;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 章節與文件摘要：分組（深度、空標題、非連續章節）、短章節不呼叫 LLM、單一章節的文件摘要沿用章節、
 * 超過字數上限分段再合成、token 估計。
 */
class DocumentDigesterTest {

    private static DigestChunk chunk(int ordinal, String content, String... heading) {
        return new DigestChunk(UUID.randomUUID(), ordinal, "TEXT", content, List.of(heading), ordinal + 1,
                ordinal + 1);
    }

    /** 假的 LLM：記錄呼叫，回傳「摘要(用途)」。 */
    private final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    private final DocumentDigester.Summarize llm = (role, purpose, prompt) -> {
        calls.add(purpose);
        return "摘要(" + purpose + ")";
    };
    private final DocumentDigester.Embed embed = texts -> texts.stream().map(t -> new float[] {1f}).toList();

    @Test
    void groupsByHeadingPrefixKeepingFirstAppearanceOrder() {
        List<DigestChunk> chunks = List.of(
                chunk(0, "封面"),
                chunk(1, "a", "壹、前言"),
                chunk(2, "b", "貳、結果", "一、勞動力"),
                chunk(3, "c", "貳、結果", "二、失業"),
                chunk(4, "d", "壹、前言"));

        List<DocumentDigester.Section> s1 = DocumentDigester.group(chunks, 1);
        assertThat(s1).extracting(DocumentDigester.Section::headingPath)
                .containsExactly(List.of(), List.of("壹、前言"), List.of("貳、結果"));
        assertThat(s1.get(1).chunks()).hasSize(2);

        List<DocumentDigester.Section> s2 = DocumentDigester.group(chunks, 2);
        assertThat(s2).hasSize(4);
    }

    @Test
    void shortSectionsSkipLlmAndSingleSectionReusesDigest() {
        DocumentDigester d = new DocumentDigester(llm, embed, new DigestOptions(1, 4000, 50, 4));
        List<DigestRow> rows = d.digest(UUID.randomUUID(), List.of(chunk(0, "短內容", "壹、前言")));

        assertThat(calls).isEmpty();
        assertThat(rows).extracting(DigestRow::level).containsExactly("DOCUMENT", "SECTION");
        assertThat(rows.get(0).content()).isEqualTo(rows.get(1).content()).isEqualTo("短內容");
    }

    @Test
    void longSectionsAreSummarizedAndDocumentSynthesized() {
        String longText = "勞".repeat(120);
        DocumentDigester d = new DocumentDigester(llm, embed, new DigestOptions(1, 100, 50, 4));
        List<DigestRow> rows = d.digest(UUID.randomUUID(), List.of(
                chunk(0, longText, "壹"), chunk(1, longText, "壹"), chunk(2, longText, "貳")));

        // 壹：兩塊各超過上限 → 兩次分段摘要＋一次合成；貳：一次摘要；文件：一次合成
        assertThat(calls).filteredOn("digest-section-part"::equals).hasSize(2);
        assertThat(calls).filteredOn("digest-section"::equals).hasSize(2);
        assertThat(calls).filteredOn("digest-document"::equals).hasSize(1);
        DigestRow doc = rows.get(0);
        assertThat(doc.level()).isEqualTo("DOCUMENT");
        assertThat(doc.chunkIds()).hasSize(3);
        assertThat(doc.sourceTokens()).isEqualTo(360);
        assertThat(rows.get(1).pageFrom()).isEqualTo(1);
        assertThat(rows.get(1).pageTo()).isEqualTo(2);
    }

    /** 品質檢查：第一版不合格 → 帶原因重寫；重寫仍不合格 → 取較好的一版並標待審；短章節不送 Jev。 */
    @Test
    void qualityCheckRewritesOnceAndFlagsReview() {
        String longText = "勞".repeat(120);
        List<String> judged = Collections.synchronizedList(new ArrayList<>());
        DocumentDigester.Judge judge = (summary, source) -> {
            judged.add(summary);
            // 第一版有依據但漏結論；重寫版兩者皆過
            return summary.contains("rewrite") ? new DocumentDigester.Quality(0.9, 0.9)
                    : new DocumentDigester.Quality(0.9, 0.2);
        };
        DocumentDigester d = new DocumentDigester(llm, embed, judge,
                new DigestOptions(1, 4000, 50, 4, true, 0.5, 0.5, 8000, true));
        List<DigestRow> rows = d.digest(UUID.randomUUID(), List.of(chunk(0, longText, "壹"), chunk(1, "短", "貳")));

        DigestRow first = rows.get(1);
        assertThat(first.rewritten()).isTrue();
        assertThat(first.needsReview()).isFalse();
        assertThat(first.content()).isEqualTo("摘要(digest-section-rewrite)");
        DigestRow shortOne = rows.get(2);
        assertThat(shortOne.support()).isEqualTo(1.0);
        assertThat(shortOne.rewritten()).isFalse();
        // 章節兩次＋文件（第一版、重寫）兩次；短章節不送
        assertThat(judged).hasSize(4);

        // 重寫也不合格：保留較好的一版並標記待審
        DocumentDigester strict = new DocumentDigester(llm, embed, (s, src) -> new DocumentDigester.Quality(0.1, 0.1),
                new DigestOptions(1, 4000, 50, 4, true, 0.5, 0.5, 8000, true));
        DigestRow bad = strict.digest(UUID.randomUUID(), List.of(chunk(0, longText, "壹"))).get(1);
        assertThat(bad.needsReview()).isTrue();
        assertThat(bad.rewritten()).isTrue();
    }

    /** 分段摘要的章節：合成結果對照各段摘要判斷，不送截斷的原文。 */
    @Test
    void multiPartSectionIsJudgedAgainstPartSummaries() {
        String longText = "勞".repeat(120);
        List<String> sources = Collections.synchronizedList(new ArrayList<>());
        DocumentDigester d = new DocumentDigester(llm, embed, (s, src) -> {
            sources.add(src);
            return new DocumentDigester.Quality(0.9, 0.9);
        }, new DigestOptions(1, 100, 50, 4, true, 0.5, 0.5, 100, true));
        d.digest(UUID.randomUUID(), List.of(chunk(0, longText, "壹"), chunk(1, longText, "壹")));

        assertThat(sources).hasSize(1);
        assertThat(sources.get(0)).contains("摘要(digest-section-part)").doesNotContain("勞");
    }

    @Test
    void tokenEstimateCountsCjkAsOneAndOthersByFour() {
        assertThat(DocumentDigester.tokens("勞動力")).isEqualTo(3);
        assertThat(DocumentDigester.tokens("abcdefgh")).isEqualTo(2);
        assertThat(DocumentDigester.tokens("勞動 2020")).isEqualTo(4);
    }
}
