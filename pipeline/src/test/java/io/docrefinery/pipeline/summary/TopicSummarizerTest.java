package io.docrefinery.pipeline.summary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.docrefinery.llm.chat.LlmGateway;
import io.docrefinery.llm.chat.ModelRole;
import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.storage.summary.SummaryInput;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 報告×議題摘要：只用該議題的切塊；重點必須引用存在的切塊（引用白名單）；Jev 檢查重點是否由來源支持；
 * 輸入過長時分組摘要再合成（map-reduce）。
 */
class TopicSummarizerTest {

    private static final UUID DOC = UUID.fromString("00000000-0000-0000-0000-0000000000dd");
    private final LlmGateway gateway = mock(LlmGateway.class);
    private final JevClient jev = mock(JevClient.class);

    private final SummaryInput c1 = input(0, 1, "非典型工作者 79.9 萬人。");
    private final SummaryInput c2 = input(1, 2, "想改做全時工作者 6.7 萬人。");

    @Test
    void singleCallKeepsValidCitationsAndChecksSupport() {
        when(gateway.structured(eq(ModelRole.SUMMARY), eq("summary-map"), anyString(), eq(TopicSummarizer.Points.class),
                eq("document:" + DOC))).thenReturn(new TopicSummarizer.Points(List.of(
                        new TopicSummarizer.RawPoint("非典型工作者約 80 萬人", List.of("1")),
                        new TopicSummarizer.RawPoint("想轉全時者 6.7 萬人", List.of("2", "9")),
                        new TopicSummarizer.RawPoint("引用不存在的切塊", List.of("7")))));
        // 依重點內容回應（支持檢查平行送出，順序不固定）
        when(jev.ask(eq("summary-support"), anyMap(), anyMap(), eq("document:" + DOC))).thenAnswer(inv -> {
            Map<String, Object> state = inv.getArgument(1);
            double p = ((String) state.get("point")).startsWith("非典型") ? 0.95 : 0.2;
            return Map.of("supported", new JevAnswer.Noul(p));
        });

        TopicSummaryResult r = new TopicSummarizer(gateway, jev, new SummaryOptions(6000, 8, 1500, 0.5))
                .summarize(DOC, "就業與勞動", List.of(c1, c2));

        // 引用不存在的切塊（C7）整點剔除；C9 只剔除該引用
        assertThat(r.points()).extracting(SummaryPoint::text).containsExactly("非典型工作者約 80 萬人", "想轉全時者 6.7 萬人");
        assertThat(r.points().get(1).sources()).extracting(SummaryPoint.Source::chunkId).containsExactly(c2.chunkId());
        assertThat(r.points().get(1).sources().getFirst().pageFrom()).isEqualTo(2);
        assertThat(r.points().get(0).support()).isEqualTo(0.95);
        assertThat(r.points().get(0).needsReview()).isFalse();
        // 不支持的不刪，標記待審
        assertThat(r.points().get(1).needsReview()).isTrue();
        assertThat(r.chunkIds()).containsExactly(c1.chunkId(), c2.chunkId());
        verify(gateway, never()).structured(eq(ModelRole.SYNTHESIS), any(), any(), any(), any());
    }

    /** 提示詞以 C1、C2 編號列出切塊（含標題路徑），模型以編號引用。 */
    @Test
    void promptNumbersChunks() {
        when(gateway.structured(any(), any(), anyString(), eq(TopicSummarizer.Points.class), any()))
                .thenReturn(new TopicSummarizer.Points(List.of()));

        new TopicSummarizer(gateway, null, new SummaryOptions(6000, 8, 1500, 0.5)).summarize(DOC, "就業與勞動", List.of(c1, c2));

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(gateway).structured(any(), any(), prompt.capture(), any(), any());
        assertThat(prompt.getValue()).contains("[C1]", "[C2]", "就業與勞動", "非典型工作者 79.9 萬人", "壹、就業");
    }

    /** 輸入超過上限：分組各摘要（SUMMARY），再合成一次（SYNTHESIS），合成結果仍只能引用原始切塊。 */
    @Test
    void mapReduceWhenTooLong() {
        SummaryInput a = input(0, 1, "甲".repeat(40));
        SummaryInput b = input(1, 1, "乙".repeat(40));
        SummaryInput c = input(2, 2, "丙".repeat(40));
        when(gateway.structured(eq(ModelRole.SUMMARY), eq("summary-map"), anyString(), eq(TopicSummarizer.Points.class), any()))
                .thenReturn(new TopicSummarizer.Points(List.of(new TopicSummarizer.RawPoint("分組重點", List.of("1")))),
                        new TopicSummarizer.Points(List.of(new TopicSummarizer.RawPoint("分組重點二", List.of("3")))));
        when(gateway.structured(eq(ModelRole.SYNTHESIS), eq("summary-reduce"), anyString(), eq(TopicSummarizer.Points.class), any()))
                .thenReturn(new TopicSummarizer.Points(List.of(new TopicSummarizer.RawPoint("合成重點", List.of("C1", "3")))));

        TopicSummaryResult r = new TopicSummarizer(gateway, null, new SummaryOptions(90, 8, 1500, 0.5))
                .summarize(DOC, "x", List.of(a, b, c));

        verify(gateway, times(2)).structured(eq(ModelRole.SUMMARY), eq("summary-map"), anyString(), any(), any());
        ArgumentCaptor<String> reduce = ArgumentCaptor.forClass(String.class);
        verify(gateway, times(1)).structured(eq(ModelRole.SYNTHESIS), eq("summary-reduce"), reduce.capture(), any(), any());
        assertThat(reduce.getValue()).contains("分組重點", "[C1]", "[C3]");
        assertThat(r.points()).singleElement().satisfies(p -> {
            assertThat(p.sources()).extracting(SummaryPoint.Source::chunkId).containsExactly(a.chunkId(), c.chunkId());
            // 沒有 Jev：不做支持檢查
            assertThat(p.support()).isNull();
            assertThat(p.needsReview()).isFalse();
        });
    }

    @Test
    void capsNumberOfPoints() {
        List<TopicSummarizer.RawPoint> many = java.util.stream.IntStream.range(0, 20)
                .mapToObj(i -> new TopicSummarizer.RawPoint("重點" + i, List.of("1"))).toList();
        when(gateway.structured(any(), any(), anyString(), eq(TopicSummarizer.Points.class), any()))
                .thenReturn(new TopicSummarizer.Points(many));

        assertThat(new TopicSummarizer(gateway, null, new SummaryOptions(6000, 8, 1500, 0.5))
                .summarize(DOC, "x", List.of(c1)).points()).hasSize(8);
    }

    @Test
    void noChunksNoCalls() {
        assertThat(new TopicSummarizer(gateway, jev, new SummaryOptions(6000, 8, 1500, 0.5))
                .summarize(DOC, "x", List.of()).points()).isEmpty();
        verify(gateway, never()).structured(any(), any(), any(), any(), any());
    }

    /** 指紋：同一組切塊（不論順序）相同，切塊不同就不同。 */
    @Test
    void fingerprintIgnoresOrder() {
        UUID x = UUID.randomUUID();
        UUID y = UUID.randomUUID();

        assertThat(TopicSummarizer.fingerprint(List.of(x, y))).isEqualTo(TopicSummarizer.fingerprint(List.of(y, x)))
                .hasSize(64).isNotEqualTo(TopicSummarizer.fingerprint(List.of(x)));
    }

    private static SummaryInput input(int ordinal, int page, String content) {
        return new SummaryInput("就業與勞動", UUID.randomUUID(), ordinal, page, List.of("壹、就業"), content, false);
    }
}
