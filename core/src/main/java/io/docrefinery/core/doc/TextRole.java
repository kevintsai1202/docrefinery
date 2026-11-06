package io.docrefinery.core.doc;

/**
 * 文字區塊的語意角色。各引擎的標籤在 adapter 對應到這組固定值。
 */
public enum TextRole {
    TITLE,
    SECTION_HEADER,
    PARAGRAPH,
    LIST_ITEM,
    CAPTION,
    FOOTNOTE,
    PAGE_HEADER,
    PAGE_FOOTER,
    FORMULA,
    CODE,
    /** 無法對應的其他標籤，原文仍保留。 */
    OTHER
}
