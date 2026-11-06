package io.docrefinery.core.doc;

import tools.jackson.databind.json.JsonMapper;

/**
 * UnifiedDoc 的 JSON 序列化工具。集中一處設定，確保快取、溯源、測試看到的格式一致。
 */
public final class UnifiedDocJson {

    /** 共用的 Jackson 3 mapper（執行緒安全）。Jackson 3 預設即支援 java.time 與 record。 */
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private UnifiedDocJson() {
    }

    /** 序列化成精簡 JSON。 */
    public static String write(UnifiedDoc doc) {
        return MAPPER.writeValueAsString(doc);
    }

    /** 序列化成縮排過的 JSON，給人閱讀與比對用。 */
    public static String writePretty(UnifiedDoc doc) {
        return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(doc);
    }

    /** 從 JSON 還原。 */
    public static UnifiedDoc read(String json) {
        return MAPPER.readValue(json, UnifiedDoc.class);
    }
}
