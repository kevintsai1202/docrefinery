package io.docrefinery.adapters.mineru;

import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import tools.jackson.databind.JsonNode;

/**
 * 把 MinerU 的 content_list（V1，扁平陣列、已依閱讀順序排列）轉成 UnifiedDoc。
 *
 * <p>格式要點：{@code page_idx} 從 0 起算；{@code bbox} 為 0..1000 正規化座標；表格內容是 HTML
 * （{@code table_body}）；圖片只給 {@code img_path} 路徑，內容在結果包內，需下游另行取回。
 * content_list 不含頁面尺寸，因此 {@link Page#width()} 為 null。
 */
public final class MinerUContentListMapper {

    private MinerUContentListMapper() {
    }

    /**
     * 轉換。
     *
     * @param contentList  content_list JSON 陣列
     * @param sourceName   原始檔名
     * @param sourceSha256 原始檔雜湊
     * @param engine       引擎資訊
     */
    public static UnifiedDoc map(JsonNode contentList, String sourceName, String sourceSha256, EngineInfo engine) {
        int maxPageIdx = 0;
        for (JsonNode item : contentList) {
            maxPageIdx = Math.max(maxPageIdx, item.path("page_idx").asInt(0));
        }
        /** 索引 i 存第 i+1 頁的區塊；中間沒有內容的頁也建立空頁，頁碼才連續。 */
        List<List<Block>> blocksByPage = new ArrayList<>();
        for (int i = 0; i <= maxPageIdx; i++) {
            blocksByPage.add(new ArrayList<>());
        }

        int index = 0;
        for (JsonNode item : contentList) {
            int pageIdx = item.path("page_idx").asInt(0);
            blocksByPage.get(pageIdx).addAll(toBlocks("content_list[" + index + "]", pageIdx + 1, item));
            index++;
        }

        List<Page> pages = new ArrayList<>();
        for (int i = 0; i < blocksByPage.size(); i++) {
            pages.add(new Page(i + 1, null, null, blocksByPage.get(i)));
        }
        return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, sourceName, sourceSha256, engine,
                Instant.now(), pages);
    }

    /** 依 type 轉成 0..n 個區塊（list 會展開成多個項目）。 */
    private static List<Block> toBlocks(String id, int pageNo, JsonNode item) {
        BBox bbox = bbox(item.path("bbox"));
        String text = item.path("text").asString("");
        return switch (item.path("type").asString("")) {
            case "text" -> {
                int level = item.path("text_level").asInt(0);
                yield List.of(level > 0
                        ? new TextBlock(id, pageNo, bbox, false, TextRole.SECTION_HEADER, text, level)
                        : new TextBlock(id, pageNo, bbox, false, TextRole.PARAGRAPH, text, null));
            }
            case "equation" -> List.of(new TextBlock(id, pageNo, bbox, false, TextRole.FORMULA, text, null));
            case "code" -> List.of(new TextBlock(id, pageNo, bbox, false, TextRole.CODE,
                    item.path("code_body").asString(text), null));
            case "header" -> List.of(new TextBlock(id, pageNo, bbox, true, TextRole.PAGE_HEADER, text, null));
            case "footer", "page_number" ->
                    List.of(new TextBlock(id, pageNo, bbox, true, TextRole.PAGE_FOOTER, text, null));
            case "page_footnote" -> List.of(new TextBlock(id, pageNo, bbox, false, TextRole.FOOTNOTE, text, null));
            case "list" -> listItems(id, pageNo, bbox, item);
            case "table" -> List.of(table(id, pageNo, bbox, item));
            case "image" -> List.of(image(id, pageNo, bbox, item));
            // 未知類型不讓整份文件失敗：有文字就保留為 OTHER
            default -> text.isBlank() ? List.of()
                    : List.of(new TextBlock(id, pageNo, bbox, false, TextRole.OTHER, text, null));
        };
    }

    /** list 類型：每個項目一個 LIST_ITEM，共用整個清單的框。 */
    private static List<Block> listItems(String id, int pageNo, BBox bbox, JsonNode item) {
        List<Block> blocks = new ArrayList<>();
        int i = 0;
        for (JsonNode li : item.path("list_items")) {
            blocks.add(new TextBlock(id + "/" + i, pageNo, bbox, false, TextRole.LIST_ITEM, li.asString(""), null));
            i++;
        }
        return blocks;
    }

    private static TableBlock table(String id, int pageNo, BBox bbox, JsonNode item) {
        String html = item.path("table_body").asString(null);
        HtmlTableParser.Result parsed = HtmlTableParser.parse(html);
        return new TableBlock(id, pageNo, bbox, false, parsed.numRows(), parsed.numCols(), parsed.cells(),
                joined(item.path("table_caption")), html);
    }

    private static ImageBlock image(String id, int pageNo, BBox bbox, JsonNode item) {
        String path = item.path("img_path").asString(null);
        return new ImageBlock(id, pageNo, bbox, false, mimeOf(path), null, path, joined(item.path("image_caption")));
    }

    /** 0..1000 的四元素陣列轉 BBox；格式不符回傳 null。 */
    private static BBox bbox(JsonNode b) {
        if (!b.isArray() || b.size() != 4) {
            return null;
        }
        return BBox.fromPermille(b.get(0).asDouble(), b.get(1).asDouble(), b.get(2).asDouble(), b.get(3).asDouble());
    }

    /** 字串陣列以空白串接；空陣列回傳 null。 */
    private static String joined(JsonNode array) {
        List<String> parts = new ArrayList<>();
        for (JsonNode n : array) {
            String s = n.asString("").strip();
            if (!s.isEmpty()) {
                parts.add(s);
            }
        }
        return parts.isEmpty() ? null : String.join(" ", parts);
    }

    /** 依副檔名推定圖片 MIME。 */
    private static String mimeOf(String path) {
        if (path == null) {
            return null;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        return null;
    }
}
