package io.docrefinery.pipeline.table;

import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 圖表轉數據：docling 判定為長條圖、折線圖、圓餅圖的圖片，送截圖給 LLM 轉成表格，之後與一般表格一樣正規化入庫。
 * 2026-11-08 實驗：3 張政府統計圖數值全部與圖內文字一致（含一張圖兩個圓餅圖），被誤判成長條圖的專利工程圖回答「不是數據圖」。
 *
 * <p>驗證：LLM 的數值與 docling 辨識的圖內文字（innerTexts）比對。圖上有標數值且一致比例 ≥ labelMatch 才不需待審；
 * 數值是從座標軸估讀、或對不上時仍入庫但標待審（沒有其他來源可退回）。
 */
public final class ChartTableExtractor {

    /** 送去轉數據的圖片類型（docling 本地分類）。 */
    public static final Set<String> CHART_CLASSES = Set.of("bar_chart", "line_chart", "pie_chart");

    /** 提示詞版本（變更時快取自動失效）。 */
    public static final String PROMPT_VERSION = "1";

    public static final String PROMPT = """
            這張圖片是 PDF 中被判定為圖表的區塊。請判斷它是否為呈現統計數據的圖表（長條圖、折線圖、圓餅圖等），
            若是，把圖上的數據轉成表格。只輸出 JSON，不要其他文字：
            {"isDataChart":true,"valuesLabeled":true,"charts":[{"title":"圖名","unit":"單位","header":[["項目","系列1",...]],"rows":[["類別","值1",...]]}]}
            規則：
            - 不是數據圖（例如工程圖、流程圖、照片）：{"isDataChart":false,"charts":[]}。
            - 一張圖片裡有幾個圖表就輸出幾個 charts。
            - valuesLabeled：圖上有直接標出數值為 true；需要從座標軸估讀為 false。
            - 數值照圖上的字，不要換算；估讀時取最接近的數值。""";

    /** 本機截圖來源。 */
    public interface Source {
        byte[] crop(int pageNo, BBox box);
    }

    /** 看圖呼叫（api 經 LlmGateway，含快取）。 */
    public interface Llm {
        String image(String prompt, byte[] png, String correlationId);
    }

    /**
     * 選項。
     *
     * @param minClassConfidence docling 圖片分類信心下限（專利工程圖常以低信心被判成長條圖）
     * @param labelMatch         數值與圖內文字一致的最低比例，低於此值標待審
     */
    public record Options(double minClassConfidence, double labelMatch) {
    }

    /**
     * 一個圖表轉成的表格。
     *
     * @param table       表格（id 為圖片 id，一張圖多個圖表時加「#序號」）
     * @param needsReview 是否待審
     * @param issue       待審原因；不需待審為 null
     */
    public record Chart(TableBlock table, boolean needsReview, String issue) {
    }

    private final JsonMapper json = JsonMapper.builder().build();

    /** 是否要送去轉數據（類型與分類信心）。 */
    public static boolean isCandidate(ImageBlock img, Options options) {
        return !img.furniture() && img.bbox() != null && img.pictureClass() != null
                && CHART_CLASSES.contains(img.pictureClass())
                && (img.pictureClassConfidence() == null || img.pictureClassConfidence() >= options.minClassConfidence());
    }

    /** 轉一張圖；不是候選、不是數據圖或沒有數據時回傳空清單。 */
    public List<Chart> extract(ImageBlock img, Source source, Llm llm, Options options, String correlationId) {
        if (!isCandidate(img, options)) {
            return List.of();
        }
        String reply = llm.image(PROMPT, source.crop(img.pageNo(), img.bbox()), correlationId);
        return parse(reply, img, options);
    }

    /** LLM 回覆 → 表格；並與圖內文字比對。 */
    List<Chart> parse(String reply, ImageBlock img, Options options) {
        int a = reply.indexOf('{');
        int b = reply.lastIndexOf('}');
        if (a < 0 || b <= a) {
            return List.of();
        }
        JsonNode root = json.readTree(reply.substring(a, b + 1));
        if (!root.path("isDataChart").asBoolean(false)) {
            return List.of();
        }
        boolean labeled = root.path("valuesLabeled").asBoolean(false);
        // 圖內文字逐段比對（不串接，避免相鄰數字湊出假的一致）
        List<String> inner = img.innerTexts().stream().map(LlmTableRebuilder::compact).filter(s -> !s.isEmpty())
                .toList();
        List<JsonNode> charts = new ArrayList<>();
        root.path("charts").forEach(charts::add);
        List<Chart> out = new ArrayList<>();
        for (int i = 0; i < charts.size(); i++) {
            JsonNode c = charts.get(i);
            TableBlock table = table(c, img, charts.size() > 1 ? img.id() + "#" + (i + 1) : img.id(),
                    captionTitle(img.caption(), i, charts.size()));
            if (table == null) {
                continue;
            }
            List<String> values = values(table);
            long found = values.stream().filter(v -> inner.stream().anyMatch(s -> s.contains(v))).count();
            double match = values.isEmpty() ? 0 : (double) found / values.size();
            String issue = null;
            if (!labeled) {
                issue = "圖表數值為從座標軸估讀，請人工確認";
            } else if (match < options.labelMatch()) {
                issue = "圖表數值與圖內文字一致 %.0f%%，請人工確認".formatted(match * 100);
            }
            out.add(new Chart(table, issue != null, issue));
        }
        return out;
    }

    /** 一個圖表 → TableBlock（表頭列標 columnHeader）；表名取 LLM 的圖名，沒有則取圖說「（」之前的文字。 */
    /**
     * 圖說中的圖名（docling 從文字層取得，比 LLM 看圖讀的字可靠）：取「（類型）　圖內標示…」之前的文字；
     * 有多個「圖N」時依序切開，數量和圖表數相同才採用。沒有「圖N」字樣（例如只有期間）時回 null。
     */
    static String captionTitle(String caption, int index, int count) {
        if (caption == null) {
            return null;
        }
        int cut = caption.indexOf('（');
        String head = (cut >= 0 ? caption.substring(0, cut) : caption).strip();
        String[] parts = head.split("(?=圖\\s*\\d)");
        List<String> titles = new ArrayList<>();
        for (String p : parts) {
            if (p.strip().matches("圖\\s*\\d.*")) {
                titles.add(p.strip());
            }
        }
        return titles.size() == count ? titles.get(index) : null;
    }

    private static TableBlock table(JsonNode c, ImageBlock img, String id, String captionTitle) {
        List<List<String>> header = rows(c.path("header"));
        List<List<String>> body = rows(c.path("rows"));
        if (body.isEmpty()) {
            return null;
        }
        int width = 0;
        for (List<String> r : header) {
            width = Math.max(width, r.size());
        }
        for (List<String> r : body) {
            width = Math.max(width, r.size());
        }
        List<TableCell> cells = new ArrayList<>();
        int row = 0;
        for (List<String> r : header) {
            for (int k = 0; k < width; k++) {
                cells.add(new TableCell(row, k, 1, 1, k < r.size() ? r.get(k) : "", true, false));
            }
            row++;
        }
        boolean percent = false;
        for (List<String> r : body) {
            for (int k = 0; k < width; k++) {
                String v = k < r.size() ? r.get(k) : "";
                // 圓餅圖常寫「65.10%」：數值去掉百分比符號（單位另記 %），否則正規化解析不了、還會被當成表頭
                if (k > 0 && v.strip().matches("-?[\\d.,]+\\s*[%％]")) {
                    v = v.strip().replaceAll("\\s*[%％]$", "");
                    percent = true;
                }
                cells.add(new TableCell(row, k, 1, 1, v, false, k == 0));
            }
            row++;
        }
        // 優先用圖說的圖名（文字層），其次 LLM 讀的圖名，最後圖說開頭
        String title = captionTitle != null ? captionTitle : c.path("title").asString("").strip();
        if (title.isEmpty() && img.caption() != null) {
            int cut = img.caption().indexOf('（');
            title = (cut > 0 ? img.caption().substring(0, cut) : img.caption()).strip();
        }
        String unit = c.path("unit").asString("").strip();
        if (unit.isEmpty() && percent) {
            unit = "%";
        }
        // 單位寫進表名，讓正規化的「單位：」規則取得
        String caption = unit.isEmpty() || title.contains("單位") ? title : title + "（單位：" + unit + "）";
        return new TableBlock(id, img.pageNo(), img.bbox(), false, row, width, cells, caption, null);
    }

    private static List<List<String>> rows(JsonNode arr) {
        List<List<String>> out = new ArrayList<>();
        for (JsonNode r : arr) {
            List<String> cells = new ArrayList<>();
            r.forEach(x -> cells.add(x.isNull() ? "" : x.asString()));
            out.add(cells);
        }
        return out;
    }

    /** 資料格的數值（只留數字與小數點）。 */
    private static List<String> values(TableBlock t) {
        String[][] g = t.grid();
        int header = 0;
        for (TableCell c : t.cells()) {
            if (c.columnHeader()) {
                header = Math.max(header, c.row() + 1);
            }
        }
        List<String> out = new ArrayList<>();
        for (int r = header; r < g.length; r++) {
            for (int k = 1; k < g[r].length; k++) {
                String v = LlmTableRebuilder.compact(g[r][k]);
                if (!v.isEmpty()) {
                    out.add(v);
                }
            }
        }
        return out;
    }
}
