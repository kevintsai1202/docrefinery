package io.docrefinery.core.parse;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * ParseSource 的內容雜湊：解析快取以它去重，必須穩定且與檔名無關。
 */
class ParseSourceTest {

    @Test
    void sha256IsStableAndIndependentOfFileName() {
        byte[] content = "abc".getBytes(StandardCharsets.UTF_8);

        ParseSource a = new ParseSource("a.pdf", content);
        ParseSource b = new ParseSource("b.pdf", content);

        assertThat(a.sha256())
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
                .isEqualTo(b.sha256());
    }
}
