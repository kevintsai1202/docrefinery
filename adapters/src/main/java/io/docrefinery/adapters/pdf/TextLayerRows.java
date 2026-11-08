package io.docrefinery.adapters.pdf;

import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/**
 * 依 PDF 文字層座標還原逐列清單（只用在不 OCR、直接用文字層的頁）。
 *
 * <p>解析引擎會把「專利號 A 日期 姓名」這類一列一筆的清單當成子欄位逐欄讀出（先列完全部專利號、再全部日期），
 * 列的對應就斷了。這裡取段落 bbox 內每個字的座標重組成列：
 * <ul>
 *   <li>欄位對齊一致（多數列切出相同格數）→ 改成 {@link TableBlock}；</li>
 *   <li>否則保留段落，但以換行分列。</li>
 * </ul>
 * 只處理「像清單」的段落（列多且每列短），一般內文段落不動；重組後的字元若與引擎文字差太多（座標對不上）也不動。
 */
public final class TextLayerRows {

    /** 至少幾列才視為清單。 */
    static final int MIN_ROWS = 5;
    /** 列的中位長度上限（字元），超過視為一般內文。 */
    static final int MAX_MEDIAN_ROW_CHARS = 60;
    /** 重組文字與引擎文字的非空白字元相似度下限（多重集合 Jaccard），低於此視為座標對不上。 */
    static final double MIN_CHAR_SIMILARITY = 0.9;
    /** 多數列格數相同的比例達此值才建表格。 */
    static final double TABLE_CONSISTENCY = 0.8;

    private TextLayerRows() {
    }

    /** 一個字的位置（0..1 比例，左上原點）。 */
    record Glyph(String text, double x0, double x1, double yMid, double height) {
    }

    /** 一列中由空白隔開的字詞。 */
    record Word(String text, double x0, double x1) {
    }

    /**
     * 還原指定頁的清單段落。
     *
     * @param pdf   原始 PDF
     * @param doc   引擎解析結果
     * @param pages 要處理的頁（直接用文字層的頁）
     */
    public static UnifiedDoc restore(byte[] pdf, UnifiedDoc doc, Set<Integer> pages) throws IOException {
        if (pages.isEmpty()) {
            return doc;
        }
        Map<Integer, List<Glyph>> glyphs = glyphs(pdf, pages);
        List<Page> out = new ArrayList<>();
        for (Page page : doc.pages()) {
            List<Glyph> g = glyphs.get(page.pageNo());
            if (g == null || g.isEmpty()) {
                out.add(page);
                continue;
            }
            List<Block> blocks = new ArrayList<>();
            for (Block b : page.blocks()) {
                blocks.add(b instanceof TextBlock t ? restoreBlock(t, g) : b);
            }
            out.add(page.withBlocks(blocks));
        }
        return new UnifiedDoc(doc.schemaVersion(), doc.sourceName(), doc.sourceSha256(), doc.engine(),
                doc.parsedAt(), out, doc.issues());
    }

    /** 單一段落：像清單就重組成列，否則原樣回傳。 */
    static Block restoreBlock(TextBlock t, List<Glyph> pageGlyphs) {
        if (t.furniture() || t.bbox() == null || t.text() == null
                || t.role() != TextRole.PARAGRAPH) {
            return t;
        }
        List<List<Word>> rows = rows(inside(pageGlyphs, t.bbox()));
        if (rows.size() < MIN_ROWS) {
            return t;
        }
        List<String> lines = rows.stream().map(TextLayerRows::join).toList();
        int[] lengths = lines.stream().mapToInt(String::length).sorted().toArray();
        if (lengths[lengths.length / 2] > MAX_MEDIAN_ROW_CHARS) {
            return t;
        }
        if (similarity(String.join("", lines), t.text()) < MIN_CHAR_SIMILARITY) {
            return t;
        }
        if (sameOrder(String.join(" ", lines), t.text())) {
            // 引擎已依列順序讀出（一般內文段落）：不動，避免把原檔行尾變成硬換行
            return t;
        }
        TableBlock table = asTable(t, rows);
        if (table != null) {
            return table;
        }
        return new TextBlock(t.id(), t.pageNo(), t.bbox(), false, t.role(), String.join("\n", lines), t.level());
    }

    /** 各列切成格（字詞間距大於字高視為欄間空白）；多數列格數一致才建表格。 */
    private static TableBlock asTable(TextBlock t, List<List<Word>> rows) {
        List<List<String>> cells = new ArrayList<>();
        Map<Integer, Integer> counts = new HashMap<>();
        for (List<Word> row : rows) {
            List<String> c = cells(row);
            cells.add(c);
            counts.merge(c.size(), 1, Integer::sum);
        }
        int cols = counts.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        if (cols < 2 || cols > 8 || counts.get(cols) < rows.size() * TABLE_CONSISTENCY) {
            return null;
        }
        List<TableCell> tableCells = new ArrayList<>();
        for (int r = 0; r < cells.size(); r++) {
            List<String> row = cells.get(r);
            for (int c = 0; c < cols; c++) {
                String text;
                if (c >= row.size()) {
                    text = "";
                } else if (c == cols - 1 && row.size() > cols) {
                    // 格數多於多數列：多出的併進最後一格
                    text = String.join(" ", row.subList(c, row.size()));
                } else {
                    text = row.get(c);
                }
                tableCells.add(new TableCell(r, c, 1, 1, text, false, false));
            }
        }
        return new TableBlock(t.id(), t.pageNo(), t.bbox(), false, cells.size(), cols, tableCells, null, null);
    }

    /** 一列的字詞依間距切成格：間距大於平均字寬 1.5 倍視為欄間空白（字詞間的一般空白約半個字寬）。 */
    private static List<String> cells(List<Word> row) {
        List<String> out = new ArrayList<>();
        double charWidth = row.stream().mapToDouble(w -> (w.x1() - w.x0()) / Math.max(1, w.text().length()))
                .average().orElse(0.01);
        StringBuilder cell = new StringBuilder(row.getFirst().text());
        for (int i = 1; i < row.size(); i++) {
            if (row.get(i).x0() - row.get(i - 1).x1() > charWidth * 1.5) {
                out.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(' ');
            }
            cell.append(row.get(i).text());
        }
        out.add(cell.toString());
        return out;
    }

    private static String join(List<Word> row) {
        return String.join(" ", row.stream().map(Word::text).toList());
    }

    /** bbox（略放寬）內、中心點落在框內的字。 */
    private static List<Glyph> inside(List<Glyph> glyphs, BBox box) {
        double pad = 0.005;
        List<Glyph> out = new ArrayList<>();
        for (Glyph g : glyphs) {
            double cx = (g.x0() + g.x1()) / 2;
            if (cx >= box.x0() - pad && cx <= box.x1() + pad && g.yMid() >= box.y0() - pad && g.yMid() <= box.y1() + pad) {
                out.add(g);
            }
        }
        return out;
    }

    /** 依垂直位置分列（與列中心差距小於半個字高為同列），列內依 x 排序並以間距組字詞。 */
    static List<List<Word>> rows(List<Glyph> glyphs) {
        List<Glyph> sorted = new ArrayList<>(glyphs);
        sorted.sort(Comparator.comparingDouble(Glyph::yMid));
        List<List<Glyph>> lines = new ArrayList<>();
        double lineY = Double.NaN;
        for (Glyph g : sorted) {
            if (lines.isEmpty() || Math.abs(g.yMid() - lineY) > g.height() * 0.5) {
                lines.add(new ArrayList<>());
                lineY = g.yMid();
            }
            lines.getLast().add(g);
        }
        List<List<Word>> out = new ArrayList<>();
        for (List<Glyph> line : lines) {
            line.sort(Comparator.comparingDouble(Glyph::x0));
            List<Word> words = words(line);
            if (!words.isEmpty()) {
                out.add(words);
            }
        }
        return out;
    }

    /** 一列的字組成字詞：空白字元或間距大於字寬三成時斷開。 */
    private static List<Word> words(List<Glyph> line) {
        List<Word> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        double x0 = 0;
        double x1 = 0;
        for (Glyph g : line) {
            boolean space = g.text().isBlank();
            double width = Math.max(g.x1() - g.x0(), 1e-6);
            boolean gap = sb.length() > 0 && g.x0() - x1 > width * 0.3;
            if ((space || gap) && sb.length() > 0) {
                out.add(new Word(sb.toString(), x0, x1));
                sb.setLength(0);
            }
            if (space) {
                continue;
            }
            if (sb.length() == 0) {
                x0 = g.x0();
            }
            sb.append(g.text());
            x1 = g.x1();
        }
        if (sb.length() > 0) {
            out.add(new Word(sb.toString(), x0, x1));
        }
        return out;
    }

    /**
     * 兩段文字的閱讀順序是否相同：比較相鄰字詞對（bigram），重組文字的字詞對有六成以上也出現在引擎文字中即視為同序。
     * 逐欄讀出的清單相鄰字詞完全不同（專利號後面接的是下一個專利號，而不是類別、日期）；
     * 個別字元差異（彎引號、OCR 錯字）只影響少數字詞對。
     */
    static boolean sameOrder(String rebuilt, String engine) {
        List<String> a = tokens(rebuilt);
        List<String> b = tokens(engine);
        if (a.size() < 2 || b.size() < 2) {
            return true;
        }
        Set<String> enginePairSet = new java.util.HashSet<>();
        for (int i = 0; i + 1 < b.size(); i++) {
            enginePairSet.add(b.get(i) + " " + b.get(i + 1));
        }
        int hit = 0;
        for (int i = 0; i + 1 < a.size(); i++) {
            if (enginePairSet.contains(a.get(i) + " " + a.get(i + 1))) {
                hit++;
            }
        }
        return hit >= (a.size() - 1) * 0.6;
    }

    /** 以空白切字詞，只留字母與數字（去掉標點差異）。 */
    private static List<String> tokens(String s) {
        List<String> out = new ArrayList<>();
        for (String t : s.split("\\s+")) {
            String k = t.replaceAll("[^\\p{L}\\p{N}]", "");
            if (!k.isEmpty()) {
                out.add(k);
            }
        }
        return out;
    }

    /** 兩段文字非空白字元的多重集合 Jaccard 相似度。 */
    static double similarity(String a, String b) {
        Map<Integer, Integer> ca = counts(a);
        Map<Integer, Integer> cb = counts(b);
        long inter = 0;
        long union = 0;
        Set<Integer> keys = new java.util.HashSet<>(ca.keySet());
        keys.addAll(cb.keySet());
        for (int k : keys) {
            int x = ca.getOrDefault(k, 0);
            int y = cb.getOrDefault(k, 0);
            inter += Math.min(x, y);
            union += Math.max(x, y);
        }
        return union == 0 ? 0 : (double) inter / union;
    }

    private static Map<Integer, Integer> counts(String s) {
        Map<Integer, Integer> m = new HashMap<>();
        s.codePoints().filter(c -> !Character.isWhitespace(c)).forEach(c -> m.merge(c, 1, Integer::sum));
        return m;
    }

    /** 讀出指定頁每個字的位置（以 cropbox 正規化為 0..1、左上原點）。 */
    private static Map<Integer, List<Glyph>> glyphs(byte[] pdf, Set<Integer> pages) throws IOException {
        Map<Integer, List<Glyph>> out = new HashMap<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            for (int pageNo : pages) {
                if (pageNo < 1 || pageNo > document.getNumberOfPages()) {
                    continue;
                }
                out.put(pageNo, pageGlyphs(document, pageNo));
            }
        }
        return out;
    }

    /** 一頁的字與座標（0..1、左上原點，與 {@link BBox} 相同）。 */
    static List<Glyph> pageGlyphs(PDDocument document, int pageNo) throws IOException {
        PDRectangle box = document.getPage(pageNo - 1).getCropBox();
        double w = box.getWidth();
        double h = box.getHeight();
        List<Glyph> list = new ArrayList<>();
        PDFTextStripper stripper = new PDFTextStripper() {
            @Override
            protected void processTextPosition(TextPosition p) {
                double height = Math.max(p.getHeightDir(), 1) / h;
                double base = p.getYDirAdj() / h;
                list.add(new Glyph(p.getUnicode(), p.getXDirAdj() / w, (p.getXDirAdj() + p.getWidthDirAdj()) / w,
                        base - height / 2, height));
            }
        };
        stripper.setStartPage(pageNo);
        stripper.setEndPage(pageNo);
        stripper.getText(document);
        return list;
    }

    /** bbox 內的字（供 {@link PdfRegions}）。 */
    static List<Glyph> within(List<Glyph> glyphs, BBox box) {
        return inside(glyphs, box);
    }
}
