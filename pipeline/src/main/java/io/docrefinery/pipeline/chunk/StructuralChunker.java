package io.docrefinery.pipeline.chunk;

import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.markdown.MarkdownRenderer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 結構切塊（GraphRAG 規劃 9.1 的 ①②③）：由程式依標題階層與頁碼切，不交給模型。
 *
 * <ul>
 *   <li>頁首頁尾（furniture，或角色為 PAGE_HEADER／PAGE_FOOTER）略過並記錄原因。</li>
 *   <li>標題更新標題路徑；標題文字併入其後的第一個切塊。</li>
 *   <li>正文累積到 maxChars 就切；換頁一定切（溯源以單頁為準）；單一超長段落依句末標點再切。</li>
 *   <li>表格自成一塊，緊接其後的重複表名 CAPTION 與附註（FOOTNOTE 或附註前綴開頭）併入。</li>
 *   <li>有圖說的圖片自成一塊；無圖說的圖片略過（沒有可檢索的文字）。</li>
 * </ul>
 * 執行個體無狀態，可重複使用。
 */
public class StructuralChunker {

    /** 資料區文字格比例達此值視為文字型表格（比較表、說明表），只放結構時改放全文。 */
    static final double TEXT_TABLE_RATIO = 0.5;

    private final ChunkerOptions options;

    public StructuralChunker(ChunkerOptions options) {
        this.options = options;
    }

    /**
     * 切塊並檢查覆蓋率。
     *
     * @throws ChunkCoverageException 有 Block 漏掉
     */
    public ChunkResult chunk(UnifiedDoc doc) {
        Run run = new Run();
        for (Page page : doc.pages()) {
            run.page(page);
        }
        run.flushPendingHeadings();
        ChunkResult result = new ChunkResult(run.chunks, run.skipped);
        verifyCoverage(doc, result);
        return result;
    }

    /**
     * 覆蓋率檢查：每個 Block 都要在某個切塊或略過清單中（以「頁碼:id」比對，分批合併後 id 可能跨頁重複）。
     */
    public static void verifyCoverage(UnifiedDoc doc, ChunkResult result) {
        Set<String> covered = new HashSet<>();
        for (Chunk c : result.chunks()) {
            for (String id : c.blockIds()) {
                for (int p = c.pageFrom(); p <= c.pageTo(); p++) {
                    covered.add(p + ":" + id);
                }
            }
        }
        for (SkippedBlock s : result.skipped()) {
            covered.add(s.pageNo() + ":" + s.blockId());
        }
        List<String> missing = new ArrayList<>();
        for (Page page : doc.pages()) {
            for (Block b : page.blocks()) {
                if (!covered.contains(page.pageNo() + ":" + b.id())) {
                    missing.add("p" + page.pageNo() + " " + b.id());
                }
            }
        }
        if (!missing.isEmpty()) {
            throw new ChunkCoverageException("切塊遺漏 " + missing.size() + " 個 Block：" + missing);
        }
    }

    /** 一次切塊的可變狀態。 */
    private final class Run {
        final List<Chunk> chunks = new ArrayList<>();
        final List<SkippedBlock> skipped = new ArrayList<>();
        /** 標題堆疊（層級, 文字）；TITLE 視為第 0 層。 */
        final Deque<Heading> headings = new ArrayDeque<>();
        /** 尚未落到切塊的標題（文字與 id），併入下一個切塊。 */
        final List<String> pendingHeadingLines = new ArrayList<>();
        final List<String> pendingHeadingIds = new ArrayList<>();
        /** 目前累積中的正文。 */
        final StringBuilder buffer = new StringBuilder();
        final List<String> bufferIds = new ArrayList<>();
        int currentPage;

        void page(Page page) {
            // 上一頁結尾的標題自成一塊留在原頁（正文切塊不跨頁，溯源頁碼才正確）；標題路徑仍延續到本頁
            flushPendingHeadings();
            currentPage = page.pageNo();
            List<Block> blocks = page.blocks();
            for (int i = 0; i < blocks.size(); i++) {
                Block b = blocks.get(i);
                if (isFurniture(b)) {
                    skipped.add(new SkippedBlock(page.pageNo(), b.id(), "頁首頁尾"));
                    continue;
                }
                switch (b) {
                    case TableBlock t -> i = table(t, blocks, i);
                    case ImageBlock img -> i = image(img, blocks, i);
                    case TextBlock t -> text(t, blocks, i);
                }
            }
            flushText();
        }

        void text(TextBlock t, List<Block> blocks, int i) {
            String text = t.text() == null ? "" : t.text().strip();
            if (t.role() == TextRole.TITLE || t.role() == TextRole.SECTION_HEADER) {
                flushText();
                int level = t.role() == TextRole.TITLE ? 0 : (t.level() == null ? 1 : t.level());
                while (!headings.isEmpty() && headings.peekLast().level() >= level) {
                    headings.removeLast();
                }
                headings.addLast(new Heading(level, text));
                pendingHeadingLines.add("#".repeat(Math.min(level + 1, 6)) + " " + text);
                pendingHeadingIds.add(t.id());
                return;
            }
            if (t.role() == TextRole.CAPTION && i + 1 < blocks.size() && captionOf(blocks.get(i + 1)) != null
                    && same(captionOf(blocks.get(i + 1)), text)) {
                // 表名或圖說出現在表格／圖片之前：交給下一個 Block 的切塊吸收（見 table／image 的 lookbehind）
                return;
            }
            if (text.isEmpty()) {
                skipped.add(new SkippedBlock(currentPage, t.id(), "空白文字"));
                return;
            }
            // 1～3 位的孤立數字：雙欄專利的行號（5、20、25）、頁碼、圖式頁的圖號殘字，不是內容
            if (text.length() <= 3 && text.chars().allMatch(Character::isDigit)) {
                skipped.add(new SkippedBlock(currentPage, t.id(), "孤立數字（頁碼／行號）"));
                return;
            }
            if (text.length() > options.maxChars()) {
                flushText();
                for (String piece : splitSentences(text, options.maxChars())) {
                    emit(ChunkKind.TEXT, piece, List.of(t.id()));
                }
                return;
            }
            int extra = buffer.isEmpty() ? text.length() : text.length() + 2;
            if (!buffer.isEmpty() && pendingLength() + buffer.length() + extra > options.maxChars()) {
                flushText();
            }
            if (!buffer.isEmpty()) {
                buffer.append("\n\n");
            }
            buffer.append(t.role() == TextRole.LIST_ITEM ? "- " + text : text);
            bufferIds.add(t.id());
        }

        /** 表格切塊；回傳最後一個被吸收的 Block 索引。 */
        int table(TableBlock t, List<Block> blocks, int i) {
            flushText();
            List<String> ids = new ArrayList<>();
            StringBuilder md = new StringBuilder();
            absorbPrecedingCaption(t.caption(), blocks, i, ids);
            ids.add(t.id());
            // 只放結構時：文字型表格（比較表、說明表）改放全文，否則內容會遺失
            if (!options.tableSummaryOnly()) {
                md.append(MarkdownRenderer.renderTable(t).strip());
            } else if (textRatio(t) >= TEXT_TABLE_RATIO) {
                // 文字型表格（比較表、引用清單）：一列一筆紀錄，欄名和內容放同一行，檢索才對得上
                md.append(textRecords(t));
            } else {
                md.append(tableSummary(t));
            }
            int j = i + 1;
            while (j < blocks.size() && blocks.get(j) instanceof TextBlock next && !isFurniture(next)) {
                String nt = next.text() == null ? "" : next.text().strip();
                boolean dupCaption = next.role() == TextRole.CAPTION && same(t.caption(), nt);
                boolean note = next.role() == TextRole.FOOTNOTE || startsWithNotePrefix(nt);
                if (!dupCaption && !note) {
                    break;
                }
                if (note) {
                    md.append("\n\n").append(nt);
                }
                ids.add(next.id());
                j++;
            }
            emit(ChunkKind.TABLE, md.toString(), ids);
            return j - 1;
        }

        /**
         * 文字矩陣：表名一行，之後每個資料列一行「- 列名｜欄名：內容；欄名：內容」。
         * 表頭由多層合併時以「 / 」連接；沒有表頭的欄只放內容。空格與缺值記號略過。
         */
        String textRecords(TableBlock t) {
            String[][] grid = t.grid();
            java.util.Set<Integer> headerRows = new java.util.TreeSet<>();
            for (io.docrefinery.core.doc.TableCell c : t.cells()) {
                if (c.columnHeader()) {
                    headerRows.add(c.row());
                }
            }
            int cols = grid.length == 0 ? 0 : grid[0].length;
            // 欄名：各表頭列同一欄的文字（去重）串起來
            String[] names = new String[cols];
            for (int c = 0; c < cols; c++) {
                java.util.LinkedHashSet<String> parts = new java.util.LinkedHashSet<>();
                for (int r : headerRows) {
                    String v = cellText(grid, r, c);
                    if (!v.isEmpty()) {
                        parts.add(v);
                    }
                }
                names[c] = String.join(" / ", parts);
            }
            StringBuilder sb = new StringBuilder();
            if (t.caption() != null && !t.caption().isBlank()) {
                sb.append(t.caption().strip()).append('\n');
            }
            for (int r = 0; r < grid.length; r++) {
                if (headerRows.contains(r)) {
                    continue;
                }
                String head = cellText(grid, r, 0);
                List<String> fields = new ArrayList<>();
                for (int c = 1; c < cols; c++) {
                    String v = cellText(grid, r, c);
                    if (v.isEmpty() || v.matches("[-－—…xX*]+") || (c > 1 && v.equals(cellText(grid, r, c - 1)))) {
                        continue;
                    }
                    fields.add(names[c].isEmpty() ? v : names[c] + "：" + v);
                }
                if (head.isEmpty() && fields.isEmpty()) {
                    continue;
                }
                sb.append("- ").append(head);
                if (!fields.isEmpty()) {
                    sb.append(head.isEmpty() ? "" : "｜").append(String.join("；", fields));
                }
                sb.append('\n');
            }
            return sb.toString().strip();
        }

        /** 儲存格文字（去頭尾、合併空白）。 */
        private static String cellText(String[][] grid, int r, int c) {
            if (r >= grid.length || c >= grid[r].length || grid[r][c] == null) {
                return "";
            }
            return grid[r][c].strip().replaceAll("\\s+", " ");
        }

        /** 資料區（扣除表頭列與第一欄）中文字格的比例；沒有資料格為 0。 */
        double textRatio(TableBlock t) {
            int[] counts = dataCells(t, null);
            return counts[0] + counts[1] == 0 ? 0 : (double) counts[1] / (counts[0] + counts[1]);
        }

        /**
         * 資料區的數值格與文字格數；texts 不為 null 時收集文字格內容（去重）。
         * 缺值記號（-、－、…）不算。
         */
        int[] dataCells(TableBlock t, java.util.Set<String> texts) {
            String[][] grid = t.grid();
            java.util.Set<Integer> headerRows = new java.util.HashSet<>();
            for (io.docrefinery.core.doc.TableCell c : t.cells()) {
                if (c.columnHeader()) {
                    headerRows.add(c.row());
                }
            }
            if (headerRows.isEmpty() && grid.length > 0) {
                headerRows.add(0);
            }
            int numeric = 0;
            int text = 0;
            for (int r = 0; r < grid.length; r++) {
                if (headerRows.contains(r)) {
                    continue;
                }
                for (int c = 1; c < grid[r].length; c++) {
                    String v = grid[r][c] == null ? "" : grid[r][c].strip().replaceAll("\\s+", " ");
                    if (v.isEmpty() || v.matches("[-－—…xX*]+")) {
                        continue;
                    }
                    if (v.matches("[\\d.,，\\s%()（）\\-－+]+")) {
                        numeric++;
                    } else {
                        text++;
                        if (texts != null) {
                            texts.add(v);
                        }
                    }
                }
            }
            return new int[] {numeric, text};
        }

        /**
         * 表格說明（不含數值）：表名、欄標題（多層表頭攤平去重）、列標籤（第一欄非數值的文字，最多 40 個），
         * 最後註明數值請以表格資料查詢取得。檢索靠表名與標籤命中，數字不從向量文字回答。
         */
        String tableSummary(TableBlock t) {
            String[][] grid = t.grid();
            java.util.Set<Integer> headerRows = new java.util.HashSet<>();
            for (io.docrefinery.core.doc.TableCell c : t.cells()) {
                if (c.columnHeader()) {
                    headerRows.add(c.row());
                }
            }
            if (headerRows.isEmpty() && grid.length > 0) {
                headerRows.add(0);
            }
            java.util.Set<String> cols = new java.util.LinkedHashSet<>();
            java.util.Set<String> rows = new java.util.LinkedHashSet<>();
            for (int r = 0; r < grid.length; r++) {
                for (int c = 0; c < grid[r].length; c++) {
                    String v = grid[r][c] == null ? "" : grid[r][c].strip().replaceAll("\\s+", " ");
                    if (v.isEmpty()) {
                        continue;
                    }
                    if (headerRows.contains(r)) {
                        cols.add(v);
                    } else if (c == 0 && !v.matches("[\\d.,\\s%()\\-－]+") && rows.size() < 40) {
                        rows.add(v);
                    }
                }
            }
            StringBuilder sb = new StringBuilder();
            if (t.caption() != null && !t.caption().isBlank()) {
                sb.append(t.caption().strip()).append('\n');
            }
            sb.append("欄：").append(String.join("、", cols)).append('\n');
            if (!rows.isEmpty()) {
                sb.append("列：").append(String.join("、", rows)).append('\n');
            }
            // 混合表：附上資料區的文字格（例如說明、類別名稱），數值仍不放
            java.util.Set<String> texts = new java.util.LinkedHashSet<>();
            dataCells(t, texts);
            if (!texts.isEmpty()) {
                sb.append("文字內容：").append(String.join("、", texts.stream().limit(60).toList())).append('\n');
            }
            sb.append("（表格共 ").append(t.numRows()).append(" 列 × ").append(t.numCols())
                    .append(" 欄；數值請以表格資料查詢取得）");
            return sb.toString();
        }

        /** 圖片切塊；無圖說則略過。回傳最後一個被吸收的 Block 索引。 */
        int image(ImageBlock img, List<Block> blocks, int i) {
            String caption = img.caption() == null ? "" : img.caption().strip();
            if (caption.isEmpty()) {
                skipped.add(new SkippedBlock(currentPage, img.id(), "圖片無圖說"));
                return i;
            }
            flushText();
            List<String> ids = new ArrayList<>();
            absorbPrecedingCaption(caption, blocks, i, ids);
            ids.add(img.id());
            int j = i + 1;
            if (j < blocks.size() && blocks.get(j) instanceof TextBlock next && next.role() == TextRole.CAPTION
                    && same(caption, next.text())) {
                ids.add(next.id());
                j++;
            }
            emit(ChunkKind.IMAGE, "圖：" + caption, ids);
            return j - 1;
        }

        /** 表格／圖片前一個 Block 若是相同文字的 CAPTION（text() 已略過它），補進 ids。 */
        void absorbPrecedingCaption(String caption, List<Block> blocks, int i, List<String> ids) {
            if (i > 0 && blocks.get(i - 1) instanceof TextBlock prev && prev.role() == TextRole.CAPTION
                    && same(caption, prev.text())) {
                ids.add(prev.id());
            }
        }

        void flushText() {
            if (buffer.isEmpty()) {
                return;
            }
            emit(ChunkKind.TEXT, buffer.toString(), bufferIds);
            buffer.setLength(0);
            bufferIds.clear();
        }

        /** 結尾仍有未落地的標題時自成一塊，避免遺漏。 */
        void flushPendingHeadings() {
            flushText();
            if (!pendingHeadingIds.isEmpty()) {
                emit(ChunkKind.TEXT, "", List.of());
            }
        }

        /** 產生切塊；待落地的標題放在內容最前面。 */
        void emit(ChunkKind kind, String content, List<String> blockIds) {
            List<String> ids = new ArrayList<>(pendingHeadingIds);
            ids.addAll(blockIds);
            String body = pendingHeadingLines.isEmpty() ? content
                    : String.join("\n", pendingHeadingLines) + (content.isEmpty() ? "" : "\n\n" + content);
            pendingHeadingIds.clear();
            pendingHeadingLines.clear();
            chunks.add(new Chunk(chunks.size(), kind, body, headings.stream().map(Heading::text).toList(),
                    currentPage, currentPage, new ArrayList<>(new LinkedHashSet<>(ids))));
        }

        int pendingLength() {
            return pendingHeadingLines.stream().mapToInt(l -> l.length() + 1).sum();
        }

        boolean startsWithNotePrefix(String text) {
            return options.tableNotePrefixes().stream().anyMatch(text::startsWith);
        }
    }

    /** 頁首頁尾：引擎標記 furniture，或角色為 PAGE_HEADER／PAGE_FOOTER（引擎未標時補判）。 */
    private static boolean isFurniture(Block b) {
        return b.furniture() || (b instanceof TextBlock t
                && (t.role() == TextRole.PAGE_HEADER || t.role() == TextRole.PAGE_FOOTER));
    }

    private static String captionOf(Block b) {
        return switch (b) {
            case TableBlock t -> t.caption();
            case ImageBlock i -> i.caption();
            default -> null;
        };
    }

    /** 忽略前後空白與內部空白差異比較兩段文字。 */
    private static boolean same(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return a.replaceAll("\\s+", "").equals(b.replaceAll("\\s+", ""));
    }

    /**
     * 依句末標點（。！？；及換行）切成不超過 max 字的片段；單句超長時硬切。片段串接後等於原文。
     */
    static List<String> splitSentences(String text, int max) {
        List<String> sentences = new ArrayList<>();
        int start = 0;
        for (int k = 0; k < text.length(); k++) {
            char ch = text.charAt(k);
            if (ch == '。' || ch == '！' || ch == '？' || ch == '；' || ch == '\n') {
                sentences.add(text.substring(start, k + 1));
                start = k + 1;
            }
        }
        if (start < text.length()) {
            sentences.add(text.substring(start));
        }
        List<String> pieces = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String s : sentences) {
            if (cur.length() + s.length() > max && !cur.isEmpty()) {
                pieces.add(cur.toString());
                cur.setLength(0);
            }
            while (s.length() > max) {
                pieces.add(s.substring(0, max));
                s = s.substring(max);
            }
            cur.append(s);
        }
        if (!cur.isEmpty()) {
            pieces.add(cur.toString());
        }
        return pieces;
    }

    /** 標題堆疊項目。 */
    private record Heading(int level, String text) {
    }
}
