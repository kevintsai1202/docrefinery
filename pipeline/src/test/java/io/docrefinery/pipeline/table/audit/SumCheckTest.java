package io.docrefinery.pipeline.table.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 加總一致性：合計＝各項加總（列方向與欄方向）；階層表只要有一組細項加得起來就算一致；
 * 比率、平均類不加；細項有空值不判；四捨五入誤差容許；單位不同不判。
 */
class SumCheckTest {

    private final List<SumCheck.Cell> cells = new ArrayList<>();

    private void cell(int row, int col, List<String> rowLabels, List<String> colLabels, String value) {
        cells.add(new SumCheck.Cell(row, col, rowLabels, colLabels, value == null ? null : new BigDecimal(value), "家"));
    }

    @Test
    void hierarchicalTotalMatchesOneGroupIgnoringPartialGroups() {
        cell(1, 1, List.of("總計"), List.of("家數"), "100");
        cell(2, 1, List.of("員工規模", "1~29人"), List.of("家數"), "60");
        cell(3, 1, List.of("員工規模", "30人以上"), List.of("家數"), "40");
        // 只列部分行業：加不到總計，不算錯
        cell(4, 1, List.of("製造業", "1~29人"), List.of("家數"), "30");
        cell(5, 1, List.of("製造業", "30人以上"), List.of("家數"), "20");

        assertThat(SumCheck.check(cells)).isEmpty();
    }

    @Test
    void flagsWhenNoCompleteGroupMatches() {
        cell(1, 1, List.of("總計"), List.of("家數"), "100");
        cell(2, 1, List.of("男"), List.of("家數"), "60");
        cell(3, 1, List.of("女"), List.of("家數"), "30");

        List<SumCheck.Finding> f = SumCheck.check(cells);

        assertThat(f).singleElement().satisfies(x -> {
            assertThat(x.axis()).isEqualTo(SumCheck.Axis.ROW);
            assertThat(x.row()).isEqualTo(1);
            assertThat(x.total()).isEqualByComparingTo("100");
            assertThat(x.sum()).isEqualByComparingTo("90");
            assertThat(x.parts()).hasSize(2);
        });
    }

    @Test
    void subtotalInsideGroupAndSumOfSubtotals() {
        cell(1, 1, List.of("總計"), List.of("人"), "11");
        cell(2, 1, List.of("甲", "合計"), List.of("人"), "6");
        cell(3, 1, List.of("甲", "a"), List.of("人"), "2");
        cell(4, 1, List.of("甲", "b"), List.of("人"), "4");
        cell(5, 1, List.of("乙", "合計"), List.of("人"), "5");
        cell(6, 1, List.of("乙", "a"), List.of("人"), "1");
        cell(7, 1, List.of("乙", "b"), List.of("人"), "2");

        // 乙的小計 5 ≠ 1+2；總計 11 = 6+5（各組小計）
        assertThat(SumCheck.check(cells)).singleElement()
                .satisfies(x -> assertThat(x.row()).isEqualTo(5));
    }

    @Test
    void columnTotals() {
        cell(1, 1, List.of("109年"), List.of("總計", "件數"), "50.8");
        cell(1, 2, List.of("109年"), List.of("初次", "件數"), "30.1");
        cell(1, 3, List.of("109年"), List.of("再次", "件數"), "20.0");

        assertThat(SumCheck.check(cells)).singleElement().satisfies(x -> {
            assertThat(x.axis()).isEqualTo(SumCheck.Axis.COLUMN);
            assertThat(x.col()).isEqualTo(1);
        });
    }

    @Test
    void skipsRatesNullsAndUnitMismatch() {
        // 比率列
        cell(1, 1, List.of("較上年增減%"), List.of("總計"), "5");
        cell(1, 2, List.of("較上年增減%"), List.of("男"), "1");
        cell(1, 3, List.of("較上年增減%"), List.of("女"), "1");
        // 細項有空值
        cell(2, 1, List.of("人數"), List.of("總計"), "100");
        cell(2, 2, List.of("人數"), List.of("男"), null);
        cell(2, 3, List.of("人數"), List.of("女"), "1");
        // 單位不同
        cells.add(new SumCheck.Cell(3, 1, List.of("金額"), List.of("總計"), new BigDecimal("100"), "億元"));
        cells.add(new SumCheck.Cell(3, 2, List.of("金額"), List.of("男"), new BigDecimal("1"), "萬元"));
        cells.add(new SumCheck.Cell(3, 3, List.of("金額"), List.of("女"), new BigDecimal("1"), "萬元"));

        assertThat(SumCheck.check(cells)).isEmpty();
    }

    @Test
    void roundingTolerance() {
        cell(1, 1, List.of("總計"), List.of("萬人"), "10.1");
        cell(2, 1, List.of("a"), List.of("萬人"), "3.4");
        cell(3, 1, List.of("b"), List.of("萬人"), "3.4");
        cell(4, 1, List.of("c"), List.of("萬人"), "3.4");
        assertThat(SumCheck.check(cells)).as("差 0.1，三項各四捨五入 0.05 內").isEmpty();

        cells.clear();
        cell(1, 1, List.of("計"), List.of("萬人"), "0.4");
        cell(2, 1, List.of("男"), List.of("萬人"), "0.1");
        cell(3, 1, List.of("女"), List.of("萬人"), "0.2");
        assertThat(SumCheck.check(cells)).as("合計本身也四捨五入：差 0.1 < 3 × 0.05").isEmpty();

        cells.clear();
        cell(1, 1, List.of("總計"), List.of("萬人"), "10.5");
        cell(2, 1, List.of("a"), List.of("萬人"), "3.4");
        cell(3, 1, List.of("b"), List.of("萬人"), "3.4");
        cell(4, 1, List.of("c"), List.of("萬人"), "3.4");
        assertThat(SumCheck.check(cells)).hasSize(1);
    }

    @Test
    void groupsThatCannotBeSumsAreSkipped() {
        // 另一方向的比率：合計介於細項之間（加權平均），不是加總
        cell(1, 1, List.of("總計"), List.of("很滿意"), "23.4");
        cell(2, 1, List.of("教育程度", "國中"), List.of("很滿意"), "26.9");
        cell(3, 1, List.of("教育程度", "大學"), List.of("很滿意"), "22.9");
        // 百分比分配表中的樣本數（>100）不算細項
        cell(5, 11, List.of("全體"), List.of("總計"), "100.0");
        cell(5, 12, List.of("全體"), List.of("樣本數"), "994");
        cell(5, 15, List.of("全體"), List.of("樣本數(家)"), "65");
        cell(5, 16, List.of("全體"), List.of("平均(分)"), "64.4");
        cell(5, 13, List.of("全體"), List.of("滿意"), "60.0");
        cell(5, 14, List.of("全體"), List.of("不滿意"), "40.0");
        // 複選題
        cell(6, 11, List.of("困難"), List.of("總計"), "100.0");
        cell(6, 12, List.of("困難"), List.of("遇到困難(可複選) ", "經歷不足"), "54.1");
        cell(6, 13, List.of("困難"), List.of("遇到困難(可複選) ", "技能不足"), "60.9");

        assertThat(SumCheck.check(cells)).isEmpty();
    }

    @Test
    void implicitSubtotalAndMixedSubtotalsWithLeaves() {
        // 「臺灣地區」是隱含小計：總計＝臺灣地區＝北＋南
        cell(1, 1, List.of("總計"), List.of("人"), "100");
        cell(2, 1, List.of("實數", "臺灣地區"), List.of("人"), "100");
        cell(3, 1, List.of("實數", "北部"), List.of("人"), "70");
        cell(4, 1, List.of("實數", "南部"), List.of("人"), "30");
        // 隱含小計與其他細項並列：總計 105 ＝ 臺灣地區 100 ＋ 其他 5；臺灣地區 ＝ 北 70 ＋ 南 30
        cell(1, 4, List.of("總計"), List.of("人"), "105");
        cell(2, 4, List.of("實數", "臺灣地區"), List.of("人"), "100");
        cell(3, 4, List.of("實數", "北部"), List.of("人"), "70");
        cell(4, 4, List.of("實數", "南部"), List.of("人"), "30");
        cell(5, 4, List.of("實數", "其他"), List.of("人"), "5");
        // 有小計的類別＋沒有細分的類別：總計＝必須到場＋部分遠距小計＋全部遠距小計
        cell(1, 2, List.of("總計"), List.of("人"), "100.0");
        cell(2, 2, List.of("必須到場"), List.of("人"), "70.0");
        cell(3, 2, List.of("部分遠距", "小計"), List.of("人"), "25.4");
        cell(4, 2, List.of("部分遠距", "居家"), List.of("人"), "15.4");
        cell(5, 2, List.of("部分遠距", "其他"), List.of("人"), "10.0");
        cell(6, 2, List.of("全部遠距", "小計"), List.of("人"), "4.6");
        // 有細分但沒小計的類別：取各細項（未規劃＋有規劃各年齡）
        cell(1, 3, List.of("總計"), List.of("人"), "100.0");
        cell(2, 3, List.of("未規劃"), List.of("人"), "60.0");
        cell(3, 3, List.of("有規劃", "未滿50歲"), List.of("人"), "15.0");
        cell(4, 3, List.of("有規劃", "50歲以上"), List.of("人"), "25.0");

        assertThat(SumCheck.check(cells)).isEmpty();
    }
}
