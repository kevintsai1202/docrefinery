package io.docrefinery.adapters.docling;

import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.EngineInfo;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

/**
 * 把 Docling 的 DoclingDocument（docling-serve 回應中的 {@code json_content}）轉成 UnifiedDoc。
 *
 * <p>閱讀順序：DoclingDocument 的 texts / tables / pictures 是依型別分開的清單，不代表閱讀順序。
 * 真正的順序在 {@code body} 樹（以 {@code $ref} 指向各項目，群組可巢狀）。轉換時依序走訪
 * body 樹、furniture 樹，最後把沒被任何節點引用的「孤兒」項目補在所屬頁面最後，確保不遺失內容。
 *
 * <p>表格的子節點（表名、註解）會緊接在表格之後成為文字區塊；表名另外寫進 {@link TableBlock#caption()}。
 *
 * <p>圖片的子節點分三種：列在 {@code captions[]} 的照表格方式處理；其餘 label 為 caption 的
 * （Docling 常把圖標題放在子節點卻沒列進 captions）併成 {@link ImageBlock#caption()}；
 * 其他文字（圖表內的標籤、數值）收進 {@link ImageBlock#innerTexts()}，不成為獨立段落。
 */
public final class DoclingDocumentMapper {

    private DoclingDocumentMapper() {
    }

    /**
     * 轉換。
     *
     * @param doc          DoclingDocument JSON
     * @param sourceName   原始檔名
     * @param sourceSha256 原始檔雜湊
     * @param engine       引擎資訊
     */
    public static UnifiedDoc map(JsonNode doc, String sourceName, String sourceSha256, EngineInfo engine) {
        return new Walker(doc).walk(sourceName, sourceSha256, engine);
    }

    /** 單次轉換的狀態：頁面尺寸、已走訪集合、各頁區塊。 */
    private static final class Walker {

        /** 會產生區塊的項目清單名稱，依此順序補孤兒。 */
        private static final List<String> CONTENT_COLLECTIONS = List.of("texts", "tables", "pictures");

        private final JsonNode doc;
        /** 頁碼 → [寬, 高]（點）。 */
        private final Map<Integer, double[]> pageSizes = new TreeMap<>();
        /** 頁碼 → 該頁區塊（依走訪順序）。 */
        private final Map<Integer, List<Block>> blocksByPage = new TreeMap<>();
        /** 已走訪的 self_ref，避免重複輸出（同一項目可能被多處引用）。 */
        private final Set<String> visited = new HashSet<>();

        Walker(JsonNode doc) {
            this.doc = doc;
            for (JsonNode page : doc.path("pages")) {
                int no = page.path("page_no").asInt();
                JsonNode size = page.path("size");
                pageSizes.put(no, new double[]{size.path("width").asDouble(), size.path("height").asDouble()});
                blocksByPage.put(no, new ArrayList<>());
            }
        }

        /** 依 body → furniture → 孤兒 的順序走訪，組出 UnifiedDoc。 */
        UnifiedDoc walk(String sourceName, String sourceSha256, EngineInfo engine) {
            visit(doc.path("body"));
            visit(doc.path("furniture"));
            for (String collection : CONTENT_COLLECTIONS) {
                for (JsonNode item : doc.path(collection)) {
                    visit(item);
                }
            }

            List<Page> pages = new ArrayList<>();
            blocksByPage.forEach((no, blocks) -> {
                double[] size = pageSizes.get(no);
                pages.add(new Page(no, size == null ? null : size[0], size == null ? null : size[1], blocks));
            });
            return new UnifiedDoc(UnifiedDoc.CURRENT_SCHEMA_VERSION, sourceName, sourceSha256, engine,
                    Instant.now(), pages);
        }

        /** 深度優先走訪：先輸出節點本身，再依序走訪其子節點。 */
        private void visit(JsonNode node) {
            if (node == null || node.isMissingNode() || node.isNull()) {
                return;
            }
            String ref = node.path("self_ref").asString("");
            if (!ref.isEmpty() && !visited.add(ref)) {
                return;
            }
            if (ref.startsWith("#/pictures/")) {
                visitPicture(ref, node);
                return;
            }
            Block block = toBlock(ref, node);
            if (block != null) {
                blocksByPage.computeIfAbsent(block.pageNo(), k -> new ArrayList<>()).add(block);
            }
            for (JsonNode child : node.path("children")) {
                visit(resolve(child.path("$ref").asString("")));
            }
        }

        /**
         * 圖片：先收集子節點文字（圖標題、圖內文字）再建立 ImageBlock；列在 captions[] 的子節點，
         * 以及圖內的表格、圖片，在 ImageBlock 之後照一般方式走訪。
         */
        private void visitPicture(String ref, JsonNode node) {
            Set<String> captionRefs = new HashSet<>();
            for (JsonNode cap : node.path("captions")) {
                captionRefs.add(cap.path("$ref").asString(""));
            }
            /** 未列進 captions[] 但 label 為 caption 的子文字。 */
            List<String> childCaptions = new ArrayList<>();
            /** 圖內文字。 */
            List<String> inner = new ArrayList<>();
            /** ImageBlock 之後再照一般方式走訪的子節點。 */
            List<JsonNode> later = new ArrayList<>();
            for (JsonNode child : node.path("children")) {
                collectPictureChild(child.path("$ref").asString(""), captionRefs, childCaptions, inner, later);
            }
            ImageBlock image = toImage(ref, node, childCaptions, inner);
            blocksByPage.computeIfAbsent(image.pageNo(), k -> new ArrayList<>()).add(image);
            for (JsonNode n : later) {
                visit(n);
            }
        }

        /** 遞迴收集圖片子節點（群組可巢狀）；收進圖片的文字標記為已走訪，避免孤兒補回時重複出現。 */
        private void collectPictureChild(String ref, Set<String> captionRefs, List<String> childCaptions,
                                         List<String> inner, List<JsonNode> later) {
            JsonNode node = resolve(ref);
            if (node.isMissingNode()) {
                return;
            }
            if (captionRefs.contains(ref) || ref.startsWith("#/tables/") || ref.startsWith("#/pictures/")) {
                later.add(node);
                return;
            }
            if (!visited.add(ref)) {
                return;
            }
            if (ref.startsWith("#/texts/")) {
                String text = node.path("text").asString(node.path("orig").asString("")).strip();
                if (!text.isEmpty()) {
                    ("caption".equals(node.path("label").asString("")) ? childCaptions : inner).add(text);
                }
            }
            for (JsonNode child : node.path("children")) {
                collectPictureChild(child.path("$ref").asString(""), captionRefs, childCaptions, inner, later);
            }
        }

        /** 依 self_ref 所屬清單決定轉成哪種區塊；群組等結構節點回傳 null。 */
        private Block toBlock(String ref, JsonNode node) {
            if (ref.startsWith("#/texts/")) {
                return toText(ref, node);
            }
            if (ref.startsWith("#/tables/")) {
                return toTable(ref, node);
            }
            if (ref.startsWith("#/pictures/")) {
                return toImage(ref, node, List.of(), List.of());
            }
            return null;
        }

        private TextBlock toText(String ref, JsonNode node) {
            String label = node.path("label").asString("");
            TextRole role = roleOf(label);
            Integer level = role == TextRole.SECTION_HEADER && node.has("level") ? node.path("level").asInt() : null;
            String text = node.path("text").asString(node.path("orig").asString(""));
            return new TextBlock(ref, pageNo(node), bbox(node), isFurniture(node, role), role, text, level);
        }

        private TableBlock toTable(String ref, JsonNode node) {
            JsonNode data = node.path("data");
            List<TableCell> cells = new ArrayList<>();
            for (JsonNode c : data.path("table_cells")) {
                int row = c.path("start_row_offset_idx").asInt();
                int col = c.path("start_col_offset_idx").asInt();
                cells.add(new TableCell(row, col,
                        Math.max(1, c.path("end_row_offset_idx").asInt(row + 1) - row),
                        Math.max(1, c.path("end_col_offset_idx").asInt(col + 1) - col),
                        c.path("text").asString(""),
                        c.path("column_header").asBoolean(false),
                        c.path("row_header").asBoolean(false)));
            }
            return new TableBlock(ref, pageNo(node), bbox(node), isFurniture(node, null),
                    data.path("num_rows").asInt(), data.path("num_cols").asInt(), cells,
                    captionOf(node), null);
        }

        /**
         * @param childCaptions 未列進 captions[] 的圖標題子文字；captions[] 為空時用來組圖說
         * @param innerTexts    圖內文字
         */
        private ImageBlock toImage(String ref, JsonNode node, List<String> childCaptions, List<String> innerTexts) {
            JsonNode image = node.path("image");
            String uri = image.path("uri").asString(null);
            String mime = image.path("mimetype").asString(null);
            String base64 = null;
            String sourceRef = null;
            if (uri != null && uri.startsWith("data:")) {
                // data:image/png;base64,xxxx
                int comma = uri.indexOf(',');
                base64 = comma >= 0 ? uri.substring(comma + 1) : null;
                if (mime == null) {
                    int semi = uri.indexOf(';');
                    mime = semi > 5 ? uri.substring(5, semi) : null;
                }
            } else {
                sourceRef = uri;
            }
            String caption = captionOf(node);
            if (caption == null && !childCaptions.isEmpty()) {
                caption = String.join(" ", childCaptions);
            }
            // 本地圖片分類（do_picture_classification）：取最高分的類別
            String pictureClass = null;
            Double pictureConfidence = null;
            for (JsonNode a : node.path("annotations")) {
                if ("classification".equals(a.path("kind").asString(""))) {
                    for (JsonNode c : a.path("predicted_classes")) {
                        double conf = c.path("confidence").asDouble(0);
                        if (pictureConfidence == null || conf > pictureConfidence) {
                            pictureClass = c.path("class_name").asString(null);
                            pictureConfidence = conf;
                        }
                    }
                }
            }
            return new ImageBlock(ref, pageNo(node), bbox(node), isFurniture(node, null),
                    mime, base64, sourceRef, caption, innerTexts, pictureClass, pictureConfidence);
        }

        /** 把 captions 引用到的文字串接起來；沒有表名時回傳 null。 */
        private String captionOf(JsonNode node) {
            List<String> parts = new ArrayList<>();
            for (JsonNode cap : node.path("captions")) {
                String text = resolve(cap.path("$ref").asString("")).path("text").asString("");
                if (!text.isBlank()) {
                    parts.add(text.strip());
                }
            }
            return parts.isEmpty() ? null : String.join(" ", parts);
        }

        /** 依 {@code #/texts/3} 形式的參照找出項目；找不到回傳 missing node。 */
        private JsonNode resolve(String ref) {
            if (!ref.startsWith("#/")) {
                return MissingNode.getInstance();
            }
            String[] parts = ref.substring(2).split("/");
            if (parts.length == 1) {
                return doc.path(parts[0]);
            }
            return doc.path(parts[0]).path(Integer.parseInt(parts[1]));
        }

        /** 取第一個 prov 的頁碼；沒有 prov（例如非 PDF 輸入）時歸到第 1 頁。 */
        private static int pageNo(JsonNode node) {
            JsonNode prov = node.path("prov");
            return prov.isArray() && !prov.isEmpty() ? prov.get(0).path("page_no").asInt(1) : 1;
        }

        /** 取第一個 prov 的框並正規化；缺頁面尺寸時回傳 null。 */
        private BBox bbox(JsonNode node) {
            JsonNode prov = node.path("prov");
            if (!prov.isArray() || prov.isEmpty()) {
                return null;
            }
            JsonNode b = prov.get(0).path("bbox");
            double[] size = pageSizes.get(prov.get(0).path("page_no").asInt());
            if (b.isMissingNode() || size == null || size[0] <= 0 || size[1] <= 0) {
                return null;
            }
            BBox.Origin origin = "BOTTOMLEFT".equals(b.path("coord_origin").asString(""))
                    ? BBox.Origin.BOTTOM_LEFT : BBox.Origin.TOP_LEFT;
            return BBox.fromPoints(b.path("l").asDouble(), b.path("t").asDouble(),
                    b.path("r").asDouble(), b.path("b").asDouble(), size[0], size[1], origin);
        }

        /** content_layer 為 furniture，或角色本身是頁首頁尾，都視為版面裝飾。 */
        private static boolean isFurniture(JsonNode node, TextRole role) {
            return "furniture".equals(node.path("content_layer").asString(""))
                    || role == TextRole.PAGE_HEADER || role == TextRole.PAGE_FOOTER;
        }

        /** Docling 標籤 → TextRole。 */
        private static TextRole roleOf(String label) {
            return switch (label) {
                case "title" -> TextRole.TITLE;
                case "section_header" -> TextRole.SECTION_HEADER;
                case "text", "paragraph", "reference" -> TextRole.PARAGRAPH;
                case "list_item" -> TextRole.LIST_ITEM;
                case "caption" -> TextRole.CAPTION;
                case "footnote" -> TextRole.FOOTNOTE;
                case "page_header" -> TextRole.PAGE_HEADER;
                case "page_footer" -> TextRole.PAGE_FOOTER;
                case "formula" -> TextRole.FORMULA;
                case "code" -> TextRole.CODE;
                default -> TextRole.OTHER;
            };
        }
    }
}
