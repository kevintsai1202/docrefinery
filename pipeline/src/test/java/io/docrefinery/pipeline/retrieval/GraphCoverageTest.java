package io.docrefinery.pipeline.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 圖譜路線：問題比對地區、年度節點（年度認民國與西元）；兩個以上同類節點，或有比較字眼且至少一個節點才觸發；
 * 各節點的文件輪流挑選，每個地區、年度都有代表。
 */
class GraphCoverageTest {

    private static final GraphCoverage.NodeRef TPE = node("REGION", "臺北市", "臺北市");
    private static final GraphCoverage.NodeRef KHH = node("REGION", "高雄市", "高雄市");
    private static final GraphCoverage.NodeRef Y2023 = node("PERIOD", "2023", "2023 年");
    private static final GraphCoverage.NodeRef Y2024 = node("PERIOD", "2024", "2024 年");
    private static final List<GraphCoverage.NodeRef> NODES = List.of(TPE, KHH, Y2023, Y2024);

    private static GraphCoverage.NodeRef node(String kind, String key, String label) {
        return new GraphCoverage.NodeRef(UUID.randomUUID(), kind, key, label);
    }

    @Test
    void matchesRegionsAndRocOrWesternYears() {
        assertThat(GraphCoverage.match("比較臺北市與高雄市112年的失業率", NODES)).containsExactly(TPE, KHH, Y2023);
        assertThat(GraphCoverage.match("2024年的失業率", NODES)).containsExactly(Y2024);
    }

    @Test
    void triggersOnTwoNodesOfAKindOrComparisonWords() {
        assertThat(GraphCoverage.triggered("臺北市與高雄市失業率", List.of(TPE, KHH))).isTrue();
        assertThat(GraphCoverage.triggered("112年與113年失業率", List.of(Y2023, Y2024))).isTrue();
        assertThat(GraphCoverage.triggered("各縣市失業率比較，臺北市呢", List.of(TPE))).isTrue();
        assertThat(GraphCoverage.triggered("臺北市112年失業率", List.of(TPE, Y2023))).isFalse();
        assertThat(GraphCoverage.triggered("失業率", List.of())).isFalse();
    }

    @Test
    void roundRobinGivesEveryNodeARepresentative() {
        List<String> picked = GraphCoverage.roundRobin(List.of(List.of("a1", "a2", "a3"), List.of("b1"), List.of("c1", "c2")),
                4);

        assertThat(picked).containsExactly("a1", "b1", "c1", "a2");
        // 重複的只取一次
        assertThat(GraphCoverage.roundRobin(List.of(List.of("x", "y"), List.of("x", "z")), 10))
                .containsExactly("x", "y", "z");
    }
}
