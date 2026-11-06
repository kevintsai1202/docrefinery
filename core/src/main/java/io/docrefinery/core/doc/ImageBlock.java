package io.docrefinery.core.doc;

import java.util.List;

/**
 * 裁切圖片區塊（cropped image）：圖表、照片等。
 *
 * <p>圖片內容兩種來源擇一：引擎直接內嵌時放 {@code dataBase64}；引擎只給路徑或網址時放 {@code sourceRef}，
 * 由下游另行取回。兩者都可能為 null（例如 Docling 以 placeholder 模式輸出）。
 *
 * @param id         引擎原始參照
 * @param pageNo     頁碼（1 起）
 * @param bbox       版面框，可為 null
 * @param furniture  是否為裝飾內容（例如頁首 logo）
 * @param mimeType   圖片 MIME 類型，未知為 null
 * @param dataBase64 圖片內容的 Base64 字串（不含 data URI 前綴），沒有則為 null
 * @param sourceRef  引擎給的圖片路徑或網址，沒有則為 null
 * @param caption    圖說，沒有則為 null
 * @param innerTexts 圖內文字（例如圖表的標籤與數值，引擎從圖中辨識出的片段，依原順序）；1.2 版新增。
 *                   這些片段沒有結構，不放進正文 MD；日後圖表語義由視覺模型產生描述
 */
public record ImageBlock(
        String id,
        int pageNo,
        BBox bbox,
        boolean furniture,
        String mimeType,
        String dataBase64,
        String sourceRef,
        String caption,
        List<String> innerTexts) implements Block {

    public ImageBlock {
        innerTexts = innerTexts == null ? List.of() : List.copyOf(innerTexts);
    }

    /** 沒有圖內文字的圖片。 */
    public ImageBlock(String id, int pageNo, BBox bbox, boolean furniture, String mimeType, String dataBase64,
                      String sourceRef, String caption) {
        this(id, pageNo, bbox, furniture, mimeType, dataBase64, sourceRef, caption, List.of());
    }
}
