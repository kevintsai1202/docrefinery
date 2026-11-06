package io.docrefinery.api.task;

import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.storage.ObjectStore;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 把解析引擎內嵌的圖片（base64）移到物件儲存，文件內只留物件鍵。
 *
 * <p>規則：抽出的圖檔一律另存，不放資料庫。worker 在每批結果寫入資料庫之前呼叫，
 * 因此批次暫存與最終解析結果都不含圖片內容。
 *
 * <p>物件鍵：{@code images/{原始檔 sha256}/p{頁碼}-{該頁第幾張圖，0 起}.{副檔名}}。
 * 以頁碼編號而非引擎的 Block id，因為分批解析時各批的 id 會重新編號。
 * 處理後 {@link ImageBlock#dataBase64()} 為 null，{@link ImageBlock#sourceRef()} 為物件鍵。
 */
@Component
public class ImageOffloader {

    /** 物件鍵前綴。 */
    static final String PREFIX = "images/";

    private final ObjectStore store;

    public ImageOffloader(ObjectStore store) {
        this.store = store;
    }

    /**
     * 轉換文件：有內嵌內容的圖片寫入物件儲存並清掉 base64，其他區塊原樣保留。
     * 沒有內嵌圖片時回傳原物件。同鍵重複寫入會覆寫（重試時安全）。
     *
     * @throws IllegalArgumentException base64 內容不合法
     */
    public UnifiedDoc offload(UnifiedDoc doc) {
        boolean hasEmbedded = doc.images().stream().anyMatch(i -> i.dataBase64() != null);
        if (!hasEmbedded) {
            return doc;
        }
        List<Page> pages = new ArrayList<>();
        for (Page page : doc.pages()) {
            List<Block> blocks = new ArrayList<>();
            /** 本頁圖片序號，用於物件鍵。 */
            int imageIndex = 0;
            for (Block block : page.blocks()) {
                if (block instanceof ImageBlock image) {
                    blocks.add(image.dataBase64() == null ? image
                            : store(image, doc.sourceSha256(), page.pageNo(), imageIndex));
                    imageIndex++;
                } else {
                    blocks.add(block);
                }
            }
            pages.add(new Page(page.pageNo(), page.width(), page.height(), blocks));
        }
        return new UnifiedDoc(doc.schemaVersion(), doc.sourceName(), doc.sourceSha256(), doc.engine(),
                doc.parsedAt(), pages, doc.issues());
    }

    /** 寫入一張圖並回傳改指向物件鍵的區塊。 */
    private ImageBlock store(ImageBlock image, String sha256, int pageNo, int index) {
        byte[] content = Base64.getDecoder().decode(image.dataBase64());
        String key = PREFIX + sha256 + "/p" + pageNo + "-" + index + "." + extensionOf(image.mimeType());
        store.put(key, content, image.mimeType());
        return new ImageBlock(image.id(), image.pageNo(), image.bbox(), image.furniture(), image.mimeType(),
                null, key, image.caption(), image.innerTexts());
    }

    /** MIME → 副檔名；未知為 bin。 */
    private static String extensionOf(String mime) {
        if (mime == null) {
            return "bin";
        }
        return switch (mime) {
            case "image/png" -> "png";
            case "image/jpeg", "image/jpg" -> "jpg";
            case "image/webp" -> "webp";
            case "image/gif" -> "gif";
            case "image/tiff" -> "tif";
            default -> "bin";
        };
    }
}
