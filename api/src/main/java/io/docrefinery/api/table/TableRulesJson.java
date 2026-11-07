package io.docrefinery.api.table;

import io.docrefinery.core.profile.TableRules;
import io.docrefinery.core.profile.TableType;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 表格規則的 JSON 格式（設定頁「表格規則」的值）：解析、驗證（正規表示式可編譯、類型須有 id 與 name）與內建預設。
 *
 * <p>格式：{@code {"unitPatterns":[…],"labelUnits":[…],"titlePatterns":[…],"missingMarkers":[…],"types":[{"id","name","description",
 * "rowPattern","rowKeywords":[…],"headerPattern"}]}}。
 */
public final class TableRulesJson {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 沒有內建預設的領域：不做表格入庫。 */
    public static final String EMPTY = "{\"types\":[]}";

    private TableRulesJson() {
    }

    /**
     * 解析並驗證。
     *
     * @throws IllegalArgumentException JSON 格式錯誤、正規表示式無法編譯、類型缺 id 或 name（訊息可直接顯示給使用者）
     */
    public static TableRules parse(String json) {
        JsonNode root;
        try {
            root = JSON.readTree(json == null || json.isBlank() ? EMPTY : json);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("表格規則不是合法的 JSON：" + e.getOriginalMessage());
        }
        if (!root.isObject()) {
            throw new IllegalArgumentException("表格規則須為 JSON 物件");
        }
        List<String> units = regexList(root, "unitPatterns");
        List<String> titles = regexList(root, "titlePatterns");
        List<String> labelUnits = strings(root.path("labelUnits"));
        List<TableType> types = new ArrayList<>();
        for (JsonNode t : root.path("types")) {
            String id = text(t, "id");
            String name = text(t, "name");
            if (id == null || name == null) {
                throw new IllegalArgumentException("表格類型每項須有 id 與 name");
            }
            types.add(new TableType(id, name, text(t, "description"), regex(text(t, "rowPattern")),
                    strings(t.path("rowKeywords")), regex(text(t, "headerPattern"))));
        }
        java.util.Map<String, TableRules.UnitConversion> conversions = new java.util.LinkedHashMap<>();
        for (var e : root.path("unitConversions").properties()) {
            JsonNode v = e.getValue();
            if (!v.isArray() || v.size() != 2 || !v.get(1).isNumber()) {
                throw new IllegalArgumentException("單位倍率格式須為 \"原單位\": [\"標準單位\", 倍率]：" + e.getKey());
            }
            conversions.put(e.getKey(), new TableRules.UnitConversion(v.get(0).asString(), v.get(1).decimalValue()));
        }
        java.util.Map<String, List<String>> metadata = new java.util.LinkedHashMap<>();
        for (var e : root.path("documentMetadata").properties()) {
            metadata.put(e.getKey(), regexList(root.path("documentMetadata"), e.getKey()));
        }
        return new TableRules(units, labelUnits, titles, types, strings(root.path("missingMarkers")),
                strings(root.path("totalMarkers")), conversions, metadata);
    }

    /** 驗證後以縮排格式輸出（設定頁顯示用）。 */
    public static String normalize(String json) {
        parse(json);
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(JSON.readTree(json));
    }

    /** 領域的內建預設（classpath:table-rules/&lt;領域&gt;.json），沒有則為 {@link #EMPTY}。 */
    public static String defaultFor(String domainId) {
        try (InputStream in = TableRulesJson.class.getResourceAsStream("/table-rules/" + domainId + ".json")) {
            return in == null ? EMPTY : normalize(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("讀取內建表格規則失敗：" + domainId, e);
        }
    }

    private static List<String> regexList(JsonNode root, String field) {
        List<String> out = strings(root.path(field));
        out.forEach(TableRulesJson::regex);
        return out;
    }

    private static String regex(String r) {
        if (r != null) {
            try {
                Pattern.compile(r);
            } catch (PatternSyntaxException e) {
                throw new IllegalArgumentException("正規表示式有誤：" + r + "（" + e.getDescription() + "）");
            }
        }
        return r;
    }

    private static List<String> strings(JsonNode node) {
        List<String> out = new ArrayList<>();
        for (JsonNode n : node) {
            String s = n.asString("").strip();
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    private static String text(JsonNode node, String field) {
        String s = node.path(field).asString("").strip();
        return s.isEmpty() ? null : s;
    }
}
