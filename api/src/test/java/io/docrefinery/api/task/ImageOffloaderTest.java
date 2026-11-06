package io.docrefinery.api.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.doc.UnifiedDocJson;
import io.docrefinery.core.storage.ObjectStore;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * 內嵌圖片改存物件儲存：解析結果與批次內容都不得含圖片的 base64。
 */
class ImageOffloaderTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};
    private static final byte[] JPG = {(byte) 0xFF, (byte) 0xD8, 9, 9};

    private final MemoryStore store = new MemoryStore();
    private final ImageOffloader offloader = new ImageOffloader(store);

    @Test
    void movesEmbeddedImagesToStoreAndClearsBase64() {
        UnifiedDoc doc = doc(
                new Page(3, 595.0, 842.0, List.of(
                        text(3),
                        image(3, "image/png", PNG, "圖 1"),
                        image(3, "image/jpeg", JPG, null))));

        UnifiedDoc out = offloader.offload(doc);

        List<ImageBlock> images = out.images();
        assertThat(images).extracting(ImageBlock::dataBase64).containsOnlyNulls();
        assertThat(images).extracting(ImageBlock::sourceRef)
                .containsExactly("images/sha/p3-0.png", "images/sha/p3-1.jpg");
        assertThat(store.objects.get("images/sha/p3-0.png")).isEqualTo(PNG);
        assertThat(store.objects.get("images/sha/p3-1.jpg")).isEqualTo(JPG);
        assertThat(store.types.get("images/sha/p3-0.png")).isEqualTo("image/png");
        // 圖說、位置、文字區塊不變
        assertThat(images.getFirst().caption()).isEqualTo("圖 1");
        assertThat(out.textBlocks()).isEqualTo(doc.textBlocks());
        assertThat(UnifiedDocJson.write(out)).doesNotContain(Base64.getEncoder().encodeToString(PNG));
    }

    /** 圖表內文字（innerTexts）要隨圖片保留。 */
    @Test
    void keepsInnerTexts() {
        ImageBlock chart = new ImageBlock("#/pictures/0", 1, null, false, "image/png",
                Base64.getEncoder().encodeToString(PNG), null, "圖 1", List.of("65.10%"));

        UnifiedDoc out = offloader.offload(doc(new Page(1, null, null, List.of(chart))));

        assertThat(out.images().getFirst().innerTexts()).containsExactly("65.10%");
    }

    /** 頁碼不同的圖片編號各自從 0 起，分批解析時鍵也不會撞。 */
    @Test
    void keysAreUniquePerPage() {
        UnifiedDoc out = offloader.offload(doc(
                new Page(1, null, null, List.of(image(1, "image/png", PNG, null))),
                new Page(2, null, null, List.of(image(2, "image/png", PNG, null)))));

        assertThat(out.images()).extracting(ImageBlock::sourceRef)
                .containsExactly("images/sha/p1-0.png", "images/sha/p2-0.png");
    }

    /** 沒有內嵌內容的圖片（例如引擎只給路徑）原樣保留，不寫物件儲存。 */
    @Test
    void keepsImagesWithoutEmbeddedData() {
        ImageBlock ref = new ImageBlock("x", 1, null, false, "image/png", null, "images/fig.png", null);

        UnifiedDoc out = offloader.offload(doc(new Page(1, null, null, List.of(ref))));

        assertThat(out.images()).containsExactly(ref);
        assertThat(store.objects).isEmpty();
    }

    @Test
    void unknownMimeUsesBinExtension() {
        UnifiedDoc out = offloader.offload(doc(new Page(1, null, null, List.of(image(1, null, PNG, null)))));

        assertThat(out.images().getFirst().sourceRef()).isEqualTo("images/sha/p1-0.bin");
    }

    @Test
    void documentWithoutImagesIsUnchanged() {
        UnifiedDoc doc = doc(new Page(1, null, null, List.of(text(1))));

        assertThat(offloader.offload(doc)).isSameAs(doc);
    }

    @Test
    void invalidBase64Fails() {
        ImageBlock broken = new ImageBlock("x", 1, null, false, "image/png", "不是base64!!", null, null);

        assertThatThrownBy(() -> offloader.offload(doc(new Page(1, null, null, List.of(broken)))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static UnifiedDoc doc(Page... pages) {
        return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, "a.pdf", "sha", new EngineInfo("docling-serve", "1"),
                Instant.parse("2026-11-06T00:00:00Z"), List.of(pages));
    }

    private static TextBlock text(int page) {
        return new TextBlock("#/texts/0", page, null, false, TextRole.PARAGRAPH, "內文", null);
    }

    private static ImageBlock image(int page, String mime, byte[] data, String caption) {
        return new ImageBlock("#/pictures/0", page, null, false, mime, Base64.getEncoder().encodeToString(data),
                null, caption);
    }

    /** 記憶體內的物件儲存。 */
    static final class MemoryStore implements ObjectStore {
        final Map<String, byte[]> objects = new HashMap<>();
        final Map<String, String> types = new HashMap<>();

        @Override
        public void put(String key, byte[] content, String contentType) {
            objects.put(key, content);
            types.put(key, contentType);
        }

        @Override
        public Optional<byte[]> get(String key) {
            return Optional.ofNullable(objects.get(key));
        }

        @Override
        public boolean exists(String key) {
            return objects.containsKey(key);
        }
    }
}
