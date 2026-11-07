package io.docrefinery.api.settings;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * 唯讀資訊：金鑰只露前後各 4 碼；JDBC URL 內嵌的帳密遮掉。
 */
class ReadOnlySettingsTest {

    @Test
    void masksKeyKeepingHeadAndTail() {
        assertThat(ReadOnlySettings.mask("sk-abcdefghijklmnop1234")).isEqualTo("sk-a••••••••1234");
        assertThat(ReadOnlySettings.mask("short12345")).isEqualTo("••••••••45").doesNotContain("short");
        assertThat(ReadOnlySettings.mask("  ")).isEqualTo("未設定");
        assertThat(ReadOnlySettings.mask(null)).isEqualTo("未設定");
    }

    @Test
    void stripsCredentialsFromJdbcUrl() {
        assertThat(ReadOnlySettings.stripCredentials("jdbc:postgresql://h:5433/db?user=a&password=secret"))
                .isEqualTo("jdbc:postgresql://h:5433/db?user=•••&password=•••");
    }
}
