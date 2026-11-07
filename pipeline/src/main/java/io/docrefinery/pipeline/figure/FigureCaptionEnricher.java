package io.docrefinery.pipeline.figure;

import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.UnifiedDoc;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 用原文組圖說（不用視覺模型）：從全文找圖式說明（「FIG. 2 is a top view…」「圖 1 為…。」），
 * 依圖號配對到圖片，再加上圖片類型（docling 本地分類）與圖內標示（OCR 文字），寫回 {@link ImageBlock#caption()}。
 * 檢視工具直接顯示，切塊也據此建立圖片切塊供檢索。內容全取自原文、確定性、不出境。
 *
 * <p>須在分批解析合併之後執行：專利的圖式頁與說明書的圖式說明通常在不同批次。
 */
public class FigureCaptionEnricher {

    /** 英文圖式說明：FIG. 2 is …／FIGS. 3A and 3B are …（到分號或句點為止）。 */
    private static final Pattern EN_SENTENCE = Pattern.compile(
            "FIGS?\\.\\s*(\\d+[A-Z]?(?:\\s*(?:,|and|to|through|-)\\s*\\d+[A-Z]?)*)\\s+"
                    + "(?:is|are|shows?|illustrates?|depicts?|represents?)\\b.*?(?=;|\\.(?:\\s+[A-Z]|\\s*$)|$)");
    /** 中文圖式說明：圖1為…。（含句末標點）。 */
    private static final Pattern ZH_SENTENCE = Pattern.compile(
            "圖\\s*(\\d+[A-Za-z]?(?:\\s*(?:及|和|、|至)\\s*\\d+[A-Za-z]?)*)\\s*(?:為|是|係|顯示).*?[。；]");
    /** 圖號（圖說或圖內文字中）。 */
    private static final Pattern FIG_LABEL = Pattern.compile("(?:FIGS?\\.?|Fig\\.?|圖)\\s*(\\d+[A-Za-z]?)");
    /** 倒序圖號：旋轉圖式頁 OCR 常讀成「20 FIG.」。 */
    private static final Pattern FIG_LABEL_REVERSED = Pattern.compile("^(\\d+[A-Za-z]?)\\s*(?:FIGS?|Fig)\\.?$");
    /** 圖號清單中的個別圖號。 */
    private static final Pattern NUMBER = Pattern.compile("\\d+[A-Za-z]?");
    /** 圖內標示最多列幾個。 */
    private static final int MAX_LABELS = 12;

    /** docling 圖片分類 → 中文。 */
    private static final Map<String, String> CLASS_NAMES = Map.ofEntries(
            Map.entry("engineering_drawing", "工程圖"), Map.entry("flow_chart", "流程圖"),
            Map.entry("line_chart", "折線圖"), Map.entry("bar_chart", "長條圖"), Map.entry("pie_chart", "圓餅圖"),
            Map.entry("scatter_plot", "散佈圖"), Map.entry("table", "表格圖"), Map.entry("map", "地圖"),
            Map.entry("photograph", "照片"), Map.entry("natural_image", "照片"), Map.entry("logo", "標誌"),
            Map.entry("icon", "圖示"), Map.entry("bar_code", "條碼"), Map.entry("qr_code", "QR 碼"),
            Map.entry("screenshot", "螢幕截圖"), Map.entry("signature", "簽名"), Map.entry("stamp", "印章"),
            Map.entry("chemistry_molecular_structure", "化學結構"), Map.entry("chemistry_markush_structure", "化學結構"),
            Map.entry("electrical_diagram", "電路圖"), Map.entry("music", "樂譜"), Map.entry("calendar", "日曆"),
            Map.entry("other", "其他圖"));

    /** 回傳圖說補齊後的文件（其他區塊不變）。 */
    public UnifiedDoc enrich(UnifiedDoc doc) {
        Map<String, String> descriptions = descriptions(doc);
        List<Page> pages = new ArrayList<>();
        for (Page page : doc.pages()) {
            List<String> pageNumbers = standaloneNumbers(page);
            List<Block> blocks = new ArrayList<>();
            for (Block b : page.blocks()) {
                blocks.add(b instanceof ImageBlock img && !img.furniture() ? caption(img, descriptions, pageNumbers) : b);
            }
            pages.add(page.withBlocks(blocks));
        }
        return new UnifiedDoc(doc.schemaVersion(), doc.sourceName(), doc.sourceSha256(), doc.engine(),
                doc.parsedAt(), pages, doc.issues());
    }

    /** 全文的圖式說明：圖號（大寫）→ 第一次出現的說明句。 */
    static Map<String, String> descriptions(UnifiedDoc doc) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Page page : doc.pages()) {
            for (Block b : page.blocks()) {
                if (b instanceof TextBlock t && !t.furniture() && t.text() != null) {
                    collect(EN_SENTENCE.matcher(t.text()), out);
                    collect(ZH_SENTENCE.matcher(t.text()), out);
                }
            }
        }
        return out;
    }

    private static void collect(Matcher m, Map<String, String> out) {
        while (m.find()) {
            String sentence = m.group().strip();
            Matcher n = NUMBER.matcher(m.group(1));
            while (n.find()) {
                out.putIfAbsent(n.group().toUpperCase(Locale.ROOT), sentence);
            }
        }
    }

    /** 同頁孤立的 1～3 位數字（專利圖式頁的圖號常只剩數字），依出現順序。 */
    private static List<String> standaloneNumbers(Page page) {
        List<String> out = new ArrayList<>();
        for (Block b : page.blocks()) {
            if (b instanceof TextBlock t && t.text() != null) {
                String s = t.text().strip();
                if (!s.isEmpty() && s.length() <= 3 && s.chars().allMatch(Character::isDigit)) {
                    out.add(s);
                } else if (s.length() <= 12) {
                    // 同頁短文字「FIG. 20」或倒序「20 FIG.」
                    String n = label(s);
                    if (n != null) {
                        out.add(n);
                    }
                }
            }
        }
        return out;
    }

    private ImageBlock caption(ImageBlock img, Map<String, String> descriptions, List<String> pageNumbers) {
        String original = img.caption() == null ? "" : img.caption().strip();
        String number = figureNumber(original, img.innerTexts());
        boolean fromPage = false;
        if (number == null && !pageNumbers.isEmpty()) {
            number = pageNumbers.removeFirst();
            fromPage = true;
        }
        String description = number == null ? null : descriptions.get(number.toUpperCase(Locale.ROOT));
        if (fromPage && description == null) {
            number = null;
        }
        String type = img.pictureClass() == null ? null
                : CLASS_NAMES.getOrDefault(img.pictureClass(), img.pictureClass());
        List<String> labels = img.innerTexts().stream().map(String::strip).filter(s -> !s.isEmpty())
                .limit(MAX_LABELS).toList();
        if (description == null && type == null && labels.isEmpty()) {
            return img;
        }
        // 圖說只是圖號（或沒有）時，以圖號開頭；否則保留原圖說
        String head;
        if (original.isEmpty()) {
            head = number == null ? "" : (description != null && description.startsWith("圖") ? "圖" : "FIG. ") + number;
        } else {
            head = original;
        }
        StringBuilder sb = new StringBuilder(head);
        if (type != null) {
            sb.append('（').append(type).append('）');
        }
        if (description != null && !original.contains(description)) {
            sb.append('：').append(description);
        }
        if (!labels.isEmpty()) {
            sb.append(sb.isEmpty() ? "" : "　").append("圖內標示：").append(String.join("、", labels));
        }
        String caption = sb.toString().strip();
        return caption.isEmpty() || caption.equals(original) ? img : img.withCaption(caption);
    }

    /** 從圖說或圖內文字找圖號。 */
    private static String figureNumber(String caption, List<String> innerTexts) {
        String n = label(caption);
        if (n != null) {
            return n;
        }
        for (String t : innerTexts) {
            n = label(t);
            if (n != null) {
                return n;
            }
        }
        return null;
    }

    /** 文字中的圖號（正序「FIG. 2」或整段為倒序「2 FIG.」），找不到為 null。 */
    private static String label(String text) {
        Matcher r = FIG_LABEL_REVERSED.matcher(text.strip());
        if (r.find()) {
            return r.group(1);
        }
        Matcher m = FIG_LABEL.matcher(text);
        return m.find() ? m.group(1) : null;
    }
}
