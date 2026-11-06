package io.docrefinery.pipeline.chunk;

import java.util.List;

/**
 * 切塊參數。表格附註前綴屬行業慣例，之後由 Industry Profile 提供；目前用政府統計報告的預設值。
 *
 * @param maxChars          正文切塊字數上限（建議 500～800）
 * @param tableNotePrefixes 緊接在表格後、以這些字開頭的段落視為表格附註，併入表格切塊
 */
public record ChunkerOptions(int maxChars, List<String> tableNotePrefixes) {

    /** 政府統計報告常見的表格附註開頭。 */
    public static final List<String> DEFAULT_TABLE_NOTE_PREFIXES = List.of("資料來源", "說明", "附註", "註", "單位");

    public ChunkerOptions {
        if (maxChars < 20) {
            throw new IllegalArgumentException("maxChars 過小：" + maxChars);
        }
        tableNotePrefixes = List.copyOf(tableNotePrefixes);
    }

    /** 預設：800 字、政府統計附註前綴。 */
    public static ChunkerOptions defaults() {
        return new ChunkerOptions(800, DEFAULT_TABLE_NOTE_PREFIXES);
    }
}
