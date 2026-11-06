package io.docrefinery.core.doc;

/**
 * 文字區塊。
 *
 * @param id        引擎原始參照
 * @param pageNo    頁碼（1 起）
 * @param bbox      版面框，可為 null
 * @param furniture 是否為頁首頁尾等裝飾內容
 * @param role      語意角色
 * @param text      文字內容
 * @param level     標題層級（僅標題類有值，1 為最高），其餘為 null
 */
public record TextBlock(
        String id,
        int pageNo,
        BBox bbox,
        boolean furniture,
        TextRole role,
        String text,
        Integer level) implements Block {
}
