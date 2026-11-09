package io.docrefinery.pipeline.table;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 表格正規化接上進階寫法：格內單位、±誤差、截斷值、附註記號、科學記號寫入事實。 */
class NormalizerSymbolsTest {

    /** 一欄標籤＋一欄數值的小表。 */
    private static NormalizedTable normalize(String colHeader, String... rows) {
        List<TableCell> cells = new ArrayList<>();
        cells.add(new TableCell(0, 0, 1, 1, "項目", true, false));
        cells.add(new TableCell(0, 1, 1, 1, colHeader, true, false));
        for (int i = 0; i < rows.length; i++) {
            cells.add(new TableCell(i + 1, 0, 1, 1, "項目" + (i + 1), false, true));
            cells.add(new TableCell(i + 1, 1, 1, 1, rows[i], false, false));
        }
        TableBlock t = new TableBlock("#/tables/0", 1, new BBox(0, 0, 1, 1), false, rows.length + 1, 2, cells, null, null);
        return new TableNormalizer(TableExtractorTest.RULES).normalize(t, List.of());
    }

    private static NormalizedFact fact(NormalizedTable t, int row) {
        return t.facts().stream().filter(f -> f.row() == row).findFirst().orElseThrow();
    }

    @Test
    void 格內單位補上_科學記號換算() {
        NormalizedTable t = normalize("數值", "12.5%", "8.5‰", "1.2×10⁵");
        assertThat(fact(t, 1)).satisfies(f -> {
            assertThat(f.value()).isEqualByComparingTo("12.5");
            assertThat(f.unit()).isEqualTo("%");
            assertThat(f.valid()).isTrue();
        });
        assertThat(fact(t, 2).unit()).isEqualTo("‰");
        assertThat(fact(t, 3).value()).isEqualByComparingTo("120000");
        assertThat(fact(t, 3).valid()).isTrue();
    }

    @Test
    void 誤差與附註記在說明_截斷值不當精確數() {
        NormalizedTable t = normalize("數值", "12.3±0.4", "<0.1", "45.6a");
        assertThat(fact(t, 1)).satisfies(f -> {
            assertThat(f.value()).isEqualByComparingTo("12.3");
            assertThat(f.valid()).isTrue();
            assertThat(f.issue()).isEqualTo("誤差 ±0.4");
        });
        assertThat(fact(t, 2)).satisfies(f -> {
            assertThat(f.value()).isNull();
            assertThat(f.valid()).isTrue();
            assertThat(f.issue()).isEqualTo("截斷值 <0.1");
        });
        assertThat(fact(t, 3)).satisfies(f -> {
            assertThat(f.value()).isEqualByComparingTo("45.6");
            assertThat(f.issue()).isEqualTo("附註 a");
        });
    }

    @Test
    void 千分比不套百分比上限_但超過千標無效() {
        NormalizedTable t = normalize("數值", "250‰", "1200‰");
        assertThat(fact(t, 1).valid()).isTrue();
        assertThat(fact(t, 2).valid()).isFalse();
        assertThat(fact(t, 2).issue()).isEqualTo("千分比超過 1000");
    }

    @Test
    void 格內單位與欄位單位不同時標記() {
        NormalizedTable t = normalize("比率(%)", "8.5‰");
        assertThat(fact(t, 1).unit()).isEqualTo("‰");
        assertThat(fact(t, 1).issue()).isEqualTo("格內單位 ‰ 與欄位單位 % 不同");
    }
}
