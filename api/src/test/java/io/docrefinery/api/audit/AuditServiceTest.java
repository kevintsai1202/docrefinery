package io.docrefinery.api.audit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 原因判斷後的狀態：非錯誤且信心足夠才自動排除；解析錯誤或信心不足留待人工覆核。 */
class AuditServiceTest {

    @Test
    void autoClearsOnlyConfidentNonErrors() {
        assertThat(AuditService.status("ROUNDING", 0.8, 0.7)).isEqualTo("AUTO_CLEARED");
        assertThat(AuditService.status("SOURCE_AS_IS", 0.69, 0.7)).isEqualTo("OPEN");
        assertThat(AuditService.status("PARSE_ERROR", 0.99, 0.7)).isEqualTo("OPEN");
    }
}
