package io.docrefinery.api.audit;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.pipeline.table.audit.SumCheck;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 原因判斷後的狀態：非錯誤且信心足夠才自動排除；解析錯誤或信心不足留待人工覆核。 */
class AuditServiceTest {

    @Test
    void autoClearsOnlyConfidentNonErrors() {
        assertThat(AuditService.status("ROUNDING", 0.8, 0.7)).isEqualTo("AUTO_CLEARED");
        assertThat(AuditService.status("SOURCE_AS_IS", 0.69, 0.7)).isEqualTo("OPEN");
        assertThat(AuditService.status("PARSE_ERROR", 0.99, 0.7)).isEqualTo("OPEN");
    }

    @Test
    void incompleteWhenContinuedOrSystematicallyShort() {
        var shortBy = finding("10");
        var over = finding("-10");
        var tiny = finding("0.1");
        // 表名有「續」且加不滿
        assertThat(AuditService.incomplete("表9 退休年齡(續完)", List.of(shortBy), shortBy)).isTrue();
        assertThat(AuditService.incomplete("表9 退休年齡(續完)", List.of(over), over)).isFalse();
        // 差距很小（四捨五入）不算
        assertThat(AuditService.incomplete("表9 退休年齡(續完)", List.of(tiny), tiny)).isFalse();
        // 同一張表三筆以上、全部加不滿
        assertThat(AuditService.incomplete("表21", List.of(shortBy, shortBy, shortBy), shortBy)).isTrue();
        assertThat(AuditService.incomplete("表21", List.of(shortBy, shortBy), shortBy)).isFalse();
        assertThat(AuditService.incomplete("表21", List.of(shortBy, shortBy, over), shortBy)).isFalse();
    }

    private static SumCheck.Finding finding(String diff) {
        return new SumCheck.Finding(SumCheck.Axis.ROW, 1, 1, "總計", new BigDecimal("100"), BigDecimal.ONE,
                new BigDecimal(diff), List.of());
    }
}
