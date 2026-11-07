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
 * @param pictureClass           圖片類型（引擎本地分類，例如 engineering_drawing、line_chart、bar_chart、photograph），
 *                               沒有分類為 null；1.3 版新增。決定後續處理（圖說、圖表轉數據、視覺模型）
 * @param pictureClassConfidence 分類信心（0～1），沒有分類為 null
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
        List<String> innerTexts,
        String pictureClass,
        Double pictureClassConfidence) implements Block {

    public ImageBlock {
        innerTexts = innerTexts == null ? List.of() : List.copyOf(innerTexts);
    }

    /** 沒有圖內文字的圖片。 */
    public ImageBlock(String id, int pageNo, BBox bbox, boolean furniture, String mimeType, String dataBase64,
                      String sourceRef, String caption) {
        this(id, pageNo, bbox, furniture, mimeType, dataBase64, sourceRef, caption, List.of());
    }

    /** 沒有圖片分類的圖片（1.2 以前的建構方式）。 */
    public ImageBlock(String id, int pageNo, BBox bbox, boolean furniture, String mimeType, String dataBase64,
                      String sourceRef, String caption, List<String> innerTexts) {
        this(id, pageNo, bbox, furniture, mimeType, dataBase64, sourceRef, caption, innerTexts, null, null);
    }

    /** 換圖說（其餘不變）。 */
    public ImageBlock withCaption(String newCaption) {
        return new ImageBlock(id, pageNo, bbox, furniture, mimeType, dataBase64, sourceRef, newCaption, innerTexts,
                pictureClass, pictureClassConfidence);
    }

    /** 換圖片來源（例如內嵌圖改存物件儲存後只留物件鍵），其餘不變。 */
    public ImageBlock withSource(String newDataBase64, String newSourceRef) {
        return new ImageBlock(id, pageNo, bbox, furniture, mimeType, newDataBase64, newSourceRef, caption, innerTexts,
                pictureClass, pictureClassConfidence);
    }
}
