package io.docrefinery.core.doc;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * 版面區塊：文字、表格、圖片三種。同一頁的區塊依閱讀順序排列。
 *
 * <p>JSON 以 {@code type} 欄位區分子型別（text / table / image）。
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = TextBlock.class, name = "text"),
        @JsonSubTypes.Type(value = TableBlock.class, name = "table"),
        @JsonSubTypes.Type(value = ImageBlock.class, name = "image")
})
public sealed interface Block permits TextBlock, TableBlock, ImageBlock {

    /** 引擎內的原始參照（例如 Docling 的 {@code #/texts/3}），供溯源回查原始輸出。 */
    String id();

    /** 所在頁碼，從 1 起算。 */
    int pageNo();

    /** 版面框；引擎未提供時為 null。 */
    BBox bbox();

    /** 是否為頁首、頁尾、頁碼等版面裝飾內容；清洗時通常略過，但保留以便溯源。 */
    boolean furniture();
}
