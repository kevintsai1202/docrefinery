package io.docrefinery.pipeline.table;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.pipeline.table.TableNumbers.Reading;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/**
 * 統計表儲存格的進階寫法：科學記號、百分比與千分比、±誤差、截斷值、附註記號。
 * 目前樣本沒有出現這些寫法，測試用政府統計常見的標準寫法（2026-11-09 決定，遇到真實樣本再補）。
 */
class TableNumbersReadTest {

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    @Test
    void 一般數值與千分位照舊() {
        assertThat(TableNumbers.read("11 462")).isEqualTo(new Reading(d("11462"), null, null, null, null));
        assertThat(TableNumbers.read("( 0.06)").value()).isEqualByComparingTo("0.06");
    }

    @Test
    void 科學記號_乘號與上標指數() {
        assertThat(TableNumbers.read("1.2×10⁵").value()).isEqualByComparingTo("120000");
        assertThat(TableNumbers.read("1.2x10^5").value()).isEqualByComparingTo("120000");
        assertThat(TableNumbers.read("2.5×10⁻³").value()).isEqualByComparingTo("0.0025");
        assertThat(TableNumbers.read("3.4E-02").value()).isEqualByComparingTo("0.034");
        assertThat(TableNumbers.read("6.02e+5").value()).isEqualByComparingTo("602000");
    }

    @Test
    void 百分比與千分比帶出單位() {
        assertThat(TableNumbers.read("12.5%")).isEqualTo(new Reading(d("12.5"), "%", null, null, null));
        assertThat(TableNumbers.read("8.5‰")).isEqualTo(new Reading(d("8.5"), "‰", null, null, null));
        assertThat(TableNumbers.read("８．５％").unit()).isEqualTo("%");
    }

    @Test
    void 正負誤差拆成值與誤差() {
        assertThat(TableNumbers.read("12.3±0.4")).isEqualTo(new Reading(d("12.3"), null, d("0.4"), null, null));
        assertThat(TableNumbers.read("45.2 ± 1.8%")).isEqualTo(new Reading(d("45.2"), "%", d("1.8"), null, null));
    }

    @Test
    void 截斷值記下界限與符號() {
        assertThat(TableNumbers.read("<0.1")).isEqualTo(new Reading(d("0.1"), null, null, "<", null));
        assertThat(TableNumbers.read("≦0.05")).isEqualTo(new Reading(d("0.05"), null, null, "≦", null));
        assertThat(TableNumbers.read("p<0.001")).isEqualTo(new Reading(d("0.001"), null, null, "<", null));
        assertThat(TableNumbers.read(">= 100").qualifier()).isEqualTo(">=");
    }

    @Test
    void 數值後的附註記號拆出() {
        assertThat(TableNumbers.read("12.3a")).isEqualTo(new Reading(d("12.3"), null, null, null, "a"));
        assertThat(TableNumbers.read("4.5*")).isEqualTo(new Reading(d("4.5"), null, null, null, "*"));
        assertThat(TableNumbers.read("67.8ᵃ").note()).isEqualTo("a");
        assertThat(TableNumbers.read("1 234¹")).isEqualTo(new Reading(d("1234"), null, null, null, "1"));
        assertThat(TableNumbers.read("3.2%†")).isEqualTo(new Reading(d("3.2"), "%", null, null, "†"));
    }

    @Test
    void 不是數值的維持回傳null() {
        assertThat(TableNumbers.read("男性")).isNull();
        assertThat(TableNumbers.read("-")).isNull();
        assertThat(TableNumbers.read("*")).isNull();
        assertThat(TableNumbers.read("11 580 11 635")).isNull();
        assertThat(TableNumbers.read("20～29歲")).isNull();
    }

    @Test
    void 判斷數值格也認得新寫法() {
        assertThat(TableNumbers.looksNumeric("12.5%")).isTrue();
        assertThat(TableNumbers.looksNumeric("<0.1")).isTrue();
        assertThat(TableNumbers.looksNumeric("1.2×10⁵")).isTrue();
        assertThat(TableNumbers.looksNumeric("男性")).isFalse();
    }
}
