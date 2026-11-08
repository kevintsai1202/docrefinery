package io.docrefinery.pipeline.digest;

import static org.assertj.core.api.Assertions.assertThat;

import io.docrefinery.storage.chunk.ChunkDigestStore.DigestChunk;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 圖片篩選：低於門檻的圖片切塊去掉，非圖片切塊不判斷、不去掉。 */
class FigureFilterTest {

    private static DigestChunk chunk(String kind, String content) {
        return new DigestChunk(UUID.randomUUID(), 0, kind, content, List.of(), 1, 1);
    }

    @Test
    void keepsInformativeFiguresOnly() {
        DigestChunk chart = chunk("IMAGE", "圖：（長條圖）　圖內標示：32.5、29.5");
        DigestChunk drawing = chunk("IMAGE", "圖：FIG. 3（工程圖）");
        DigestChunk text = chunk("TEXT", "正文");

        List<DigestChunk> out = FigureFilter.apply(List.of(chart, drawing, text),
                c -> c.contains("長條圖") ? 0.96 : 0.04, 0.5);

        assertThat(out).containsExactly(chart, text);
    }
}
