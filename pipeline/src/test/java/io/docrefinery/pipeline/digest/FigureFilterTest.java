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

    /** 文字判斷不確定時才看圖；看不到圖（NaN）沿用文字判斷。 */
    @Test
    void visualFallbackOnlyForUncertainText() {
        DigestChunk titleOnly = chunk("IMAGE", "圖1 失業者主要原因");
        DigestChunk drawing = chunk("IMAGE", "圖：FIG. 3（工程圖）");
        DigestChunk noFile = chunk("IMAGE", "圖2 無圖檔");
        java.util.List<String> looked = new java.util.ArrayList<>();

        List<DigestChunk> out = FigureFilter.apply(List.of(titleOnly, drawing, noFile),
                c -> c.contains("工程圖") ? 0.04 : 0.56,
                c -> {
                    looked.add(c.content());
                    return c == noFile ? Double.NaN : 0.98;
                }, new FigureFilter.Options(0.5, 0.2, 0.8));

        assertThat(out).containsExactly(titleOnly, noFile);
        assertThat(looked).containsExactly("圖1 失業者主要原因", "圖2 無圖檔");
    }

    @Test
    void fitForJevKeepsWithinLimits() throws Exception {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(400, 200,
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", bos);
        java.awt.image.BufferedImage out = javax.imageio.ImageIO.read(
                new java.io.ByteArrayInputStream(FigureFilter.fitForJev(bos.toByteArray())));
        assertThat(out.getHeight()).isEqualTo(320);
        assertThat(out.getWidth()).isEqualTo(640);
    }
}
