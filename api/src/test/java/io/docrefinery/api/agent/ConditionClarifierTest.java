package io.docrefinery.api.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.mcp.agent.QueryModels.Clarification;
import io.docrefinery.mcp.agent.QueryModels.QuestionType;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 反問條件：期間優先；其次設定的維度（預設地區）。資料有兩種以上的值、問題沒提到、問題類型是查數字或趨勢才問；
 * 回答對應回維度值，查表格事實時當篩選（「全國／不分地區」＝沒有地區的事實）。
 */
class ConditionClarifierTest {

    /** 地區：全國資料（沒有地區）＋臺中市、高雄市。 */
    private static final ConditionClarifier.Dimension REGION = new ConditionClarifier.Dimension("region", "縣市",
            List.of(new ConditionClarifier.Value("臺中市", List.of("台中市", "台中"), 120),
                    new ConditionClarifier.Value("高雄市", List.of("高雄"), 40)),
            300);

    private final ConditionClarifier clarifier = new ConditionClarifier(List.of("region"));

    private Optional<Clarification> ask(String question, QuestionType type, Set<String> answered) {
        return clarifier.missing(question, type, answered, List.of("2024", "2023"), Map.of("region", REGION));
    }

    /** 只有縣市資料（沒有全國）時才問地區；期間優先。 */
    private static final ConditionClarifier.Dimension CITIES_ONLY = new ConditionClarifier.Dimension("region", "縣市",
            REGION.values(), 0);

    @Test
    void asksPeriodFirstThenRegionWhenNoNationalData() {
        assertThat(clarifier.missing("平均每戶可支配所得是多少？", QuestionType.FACT, Set.of(), List.of("2024", "2023"),
                Map.of("region", CITIES_ONLY))).get().extracting(Clarification::key).isEqualTo("period");

        Clarification region = clarifier.missing("平均每戶可支配所得是多少？", QuestionType.FACT, Set.of("period"),
                List.of("2024", "2023"), Map.of("region", CITIES_ONLY)).orElseThrow();
        assertThat(region.key()).isEqualTo("region");
        assertThat(region.question()).contains("縣市");
        // 依資料筆數排序、最後是各地區比較
        assertThat(region.options()).containsExactly("臺中市", "高雄市", "各地區比較");
    }

    /** 同時有全國與縣市資料：不問，預設用全國（問題提到縣市才用縣市）。 */
    @Test
    void nationalDataIsTheDefaultWithoutAsking() {
        assertThat(ask("平均每戶可支配所得是多少？", QuestionType.FACT, Set.of("period"))).isEmpty();
        assertThat(clarifier.filters("平均每戶可支配所得是多少？", Map.of(), Map.of("region", REGION)))
                .isEqualTo(Map.of("region", List.of(ConditionClarifier.NONE)));
        // 問題提到縣市：不套全國篩選（由檢索與指標處理）
        assertThat(clarifier.filters("台中平均每戶可支配所得是多少？", Map.of(), Map.of("region", REGION))).isEmpty();
    }

    @Test
    void doesNotAskWhenQuestionNamesARegionOrSynonym() {
        assertThat(ask("113年台中平均每戶可支配所得是多少？", QuestionType.FACT, Set.of())).isEmpty();
        assertThat(ask("113年高雄市平均每戶可支配所得是多少？", QuestionType.FACT, Set.of())).isEmpty();
    }

    @Test
    void doesNotAskRegionForSectionOrDocumentQuestions() {
        assertThat(ask("報告的調查方法是什麼？", QuestionType.SECTION, Set.of("period"))).isEmpty();
        assertThat(ask("請完整列出報告所有項目", QuestionType.FULL, Set.of("period"))).isEmpty();
        assertThat(clarifier.missing("近年趨勢如何？", QuestionType.TREND, Set.of("period"), List.of("2024", "2023"),
                Map.of("region", CITIES_ONLY))).get().extracting(Clarification::key).isEqualTo("region");
    }

    @Test
    void doesNotAskWhenDataHasOnlyOneRegion() {
        ConditionClarifier.Dimension single = new ConditionClarifier.Dimension("region", "縣市",
                List.of(new ConditionClarifier.Value("臺中市", List.of(), 10)), 0);

        assertThat(clarifier.missing("所得是多少？", QuestionType.FACT, Set.of("period"), List.of("2024", "2023"),
                Map.of("region", single))).isEmpty();
    }

    @Test
    void answersBecomeDimensionFilters() {
        Map<String, ConditionClarifier.Dimension> dims = Map.of("region", REGION);

        assertThat(clarifier.filters("問題", Map.of("region", "臺中市"), dims)).isEqualTo(Map.of("region", List.of("臺中市")));
        // 自行填寫的同義詞也對得回標準值
        assertThat(clarifier.filters("問題", Map.of("region", "台中"), dims)).isEqualTo(Map.of("region", List.of("臺中市")));
        assertThat(clarifier.filters("問題", Map.of("region", "全國／不分地區"), dims))
                .isEqualTo(Map.of("region", List.of(ConditionClarifier.NONE)));
        assertThat(clarifier.filters("問題", Map.of("region", "各地區比較"), dims)).isEmpty();
        assertThat(clarifier.filters("問題", Map.of("region", "火星"), dims)).isEmpty();
        // 沒回答地區（只答了期間）：有全國資料就預設全國
        assertThat(clarifier.filters("問題", Map.of("period", "最新一期"), dims))
                .isEqualTo(Map.of("region", List.of(ConditionClarifier.NONE)));
    }
}
