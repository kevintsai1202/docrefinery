package io.docrefinery.pipeline.table.query;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 指標選擇（不連外，沒有 Jev）：字面相近度排序、只有一個候選才自動採用、沒有候選時說明原因。
 */
class IndicatorResolverTest {

    private final IndicatorResolver resolver = new IndicatorResolver(null);

    @Test
    void ranksByCharacterOverlapWithoutAutoSelect() {
        IndicatorResolver.Resolution r = resolver.resolve("女性勞動力參與率", List.of(
                new IndicatorResolver.Candidate("平均工時", "manpower", "表3 工時", 50),
                new IndicatorResolver.Candidate("勞動力參與率", "manpower", "表1 勞動力參與率", 10),
                new IndicatorResolver.Candidate("失業率", "manpower", "表2 失業", 30)), 20, 0.8, 0.2, "t");

        assertThat(r.ranked().getFirst().candidate().indicator()).isEqualTo("勞動力參與率");
        assertThat(r.autoSelected()).isFalse();
        assertThat(r.chosen()).isNull();
        assertThat(r.reason()).contains("沒有 Jev");
    }

    @Test
    void singleCandidateIsChosenAndEmptyExplains() {
        assertThat(resolver.resolve("失業率", List.of(new IndicatorResolver.Candidate("失業率", "m", null, 1)),
                20, 0.8, 0.2, "t").autoSelected()).isTrue();
        assertThat(resolver.resolve("失業率", List.of(), 20, 0.8, 0.2, "t").reason()).contains("沒有可用的指標");
    }

    @Test
    void overlapUsesBigrams() {
        assertThat(IndicatorResolver.overlap("勞動力參與率", "勞動力參與率")).isEqualTo(1.0);
        assertThat(IndicatorResolver.overlap("失業率", "平均工時")).isZero();
    }
}
