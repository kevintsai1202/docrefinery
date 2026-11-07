package io.docrefinery.pipeline.table.align;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 指標名稱清理：實際報告中的殘留片段（英文對照、單位說明、期間、彙總字樣、拆字空白、項目編號）。
 */
class IndicatorNameTest {

    private static final Set<String> TOTALS = Set.of("總計", "合計", "小計", "計", "Total", "平均");

    @Test
    void removesResidue() {
        assertThat(clean("Average Disposable Income per Household by sex of Households Heads 平均每戶可支配所得 (按經濟戶長性別分)"))
                .isEqualTo("平均每戶可支配所得");
        assertThat(clean("Unit：％ 失 業 率 Unemployment rate")).isEqualTo("失業率");
        assertThat(clean("Labor force （千人） 勞 動 力")).isEqualTo("勞動力");
        assertThat(clean("5月 職場－按退休或退離年齡分")).isEqualTo("職場-按退休或退離年齡分");
        assertThat(clean("想另找工作原因 合計 Total")).isEqualTo("想另找工作原因");
        assertThat(clean("非典型工作者(千人)")).isEqualTo("非典型工作者");
        assertThat(clean("事務工 作人員")).isEqualTo("事務工作人員");
        assertThat(clean("(1)本業薪資")).isEqualTo("本業薪資");
        assertThat(clean("2人 2 persons")).isEqualTo("2人");
        assertThat(clean("女性 113年")).isEqualTo("女性");
    }

    @Test
    void nothingLeftBecomesEmpty() {
        assertThat(clean("Unit：％")).isEmpty();
        assertThat(clean("小 計")).isEmpty();
        assertThat(clean("113年 5月")).isEmpty();
        assertThat(clean("人、%")).isEmpty();
        assertThat(clean("萬元")).isEmpty();
        assertThat(clean("Unit： ％ 性")).isEmpty();
        assertThat(clean("平均每戶可支配所得 元")).isEqualTo("平均每戶可支配所得");
    }

    private static String clean(String s) {
        return IndicatorName.clean(s, Set.copyOf(TOTALS.stream().map(LabelKey::of).toList()),
                Set.of("%", "人", "千人", "元", "萬元"));
    }
}
