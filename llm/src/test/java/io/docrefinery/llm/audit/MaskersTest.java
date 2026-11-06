package io.docrefinery.llm.audit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * 出境前遮罩規則。
 */
class MaskersTest {

    @Test
    void masksTaiwanNationalId() {
        assertThat(Maskers.taiwanNationalId().mask("承辦人 A123456789 與 b234567890 聯絡"))
                .isEqualTo("承辦人 [身分證字號] 與 [身分證字號] 聯絡");
    }

    @Test
    void leavesOtherTextAlone() {
        assertThat(Maskers.taiwanNationalId().mask("114年非典型工作者 79.9 萬人，代碼 AB12345678"))
                .isEqualTo("114年非典型工作者 79.9 萬人，代碼 AB12345678");
    }

    @Test
    void noneKeepsText() {
        assertThat(Maskers.none().mask("A123456789")).isEqualTo("A123456789");
        assertThat(Maskers.none().mask(null)).isNull();
    }
}
