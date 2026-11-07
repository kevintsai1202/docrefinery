package io.docrefinery.core.markdown;

import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.ImageBlock;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.TextRole;
import io.docrefinery.core.doc.UnifiedDoc;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * UnifiedDoc → Markdown（GFM）。產出的 MD 是人工預覽與日後進向量資料庫的正文格式。
 *
 * <p>轉換規則：
 * <ul>
 *   <li>每頁前加頁碼標記 {@code <!-- page N -->}（見 {@link #PAGE_MARKER}），供預覽分頁、日後切塊溯源。</li>
 *   <li>標題：TITLE → {@code #}；SECTION_HEADER 層級 n → n+1 個 {@code #}（最多 6），無層級 → {@code ##}。
 *       Docling 未開 {@code do_pdf_heading_hierarchy} 時，所有標題層級都相同。</li>
 *   <li>頁首、頁尾、頁碼（furniture）不輸出。</li>
 *   <li>表格：沒有合併儲存格時輸出 GFM 表格（第一列當表頭）；有合併儲存格時輸出 HTML {@code <table>}
 *       保留 rowspan／colspan（GFM 無法表達，多層表頭攤平會錯位）。代價是進向量資料庫的文字夾帶少量 HTML 標籤。
 *       精確結構仍以 TableBlock 為準，供清洗入庫使用。</li>
 *   <li>表名、圖說只輸出一次：Docling 會把它同時放在 TableBlock/ImageBlock 的 caption 與緊接的
 *       CAPTION 文字區塊，後者在同頁有相同 caption 時略過。註解（FOOTNOTE）保留，常含單位說明。</li>
 *   <li>圖片：{@code ![圖說](連結)} 加斜體圖說；連結由 {@link ImageLinker} 決定。</li>
 *   <li>原文不做 HTML 跳脫：MD 保留原貌，顯示成 HTML 時由預覽負責跳脫。</li>
 * </ul>
 */
public final class MarkdownRenderer {

    /** 頁碼標記的格式，group(1) 為頁碼。 */
    public static final Pattern PAGE_MARKER = Pattern.compile("<!-- page (\\d+) -->");

    private MarkdownRenderer() {
    }

    /**
     * 決定 MD 中圖片的連結。預覽傳 API 網址；進向量資料庫時用物件鍵（預設）。
     */
    @FunctionalInterface
    public interface ImageLinker {

        /** 回傳圖片連結。 */
        String link(ImageBlock image);

        /** 預設：直接使用 {@link ImageBlock#sourceRef()}（物件鍵）。 */
        ImageLinker SOURCE_REF = image -> image.sourceRef() == null ? "" : image.sourceRef();
    }

    /** 以預設連結（物件鍵）轉換。 */
    public static String render(UnifiedDoc doc) {
        return render(doc, ImageLinker.SOURCE_REF);
    }

    /**
     * 轉換整份文件。
     *
     * @param doc    UnifiedDoc
     * @param linker 圖片連結產生方式
     */
    public static String render(UnifiedDoc doc, ImageLinker linker) {
        StringBuilder md = new StringBuilder();
        for (Page page : doc.pages()) {
            // 前一頁若以清單結尾，先補空行，頁碼標記才不會被併進清單項目
            ensureBlankLine(md);
            md.append("<!-- page ").append(page.pageNo()).append(" -->\n\n");
            Set<String> captions = captionsOf(page);
            if (page.layout() == null) {
                for (Block block : page.blocks()) {
                    appendBlock(md, block, captions, linker);
                }
            } else {
                appendColumns(md, page, captions, linker);
            }
        }
        return md.toString();
    }

    private static void appendBlock(StringBuilder md, Block block, Set<String> captions, ImageLinker linker) {
        if (block.furniture()) {
            return;
        }
        switch (block) {
            case TextBlock text -> appendText(md, text, captions);
            case TableBlock table -> appendTable(md, table);
            case ImageBlock image -> appendImage(md, image, linker);
        }
    }

    /**
     * 多欄頁：依閱讀順序把連續的欄內區塊收成一組分欄，跨欄區塊（標題、全寬表格）打斷分組並單獨輸出。
     * 以 HTML 註解標示（{@code <!-- columns N -->}、{@code <!-- column i -->}、{@code <!-- /columns -->}），
     * 下載的 Markdown 仍是閱讀順序，檢視工具再把標記換成並排版面。
     */
    private static void appendColumns(StringBuilder md, Page page, Set<String> captions, ImageLinker linker) {
        int count = page.layout().columns().size();
        /** 目前分組中各欄的區塊；null 表示沒有開啟中的分組。 */
        List<List<Block>> group = null;
        int current = 1;
        for (Block block : page.blocks()) {
            if (block.furniture()) {
                continue;
            }
            int col = page.layout().columnOf(block.bbox());
            if (col < 0 && block.bbox() != null) {
                // 欄間的窄區塊（專利兩欄之間的行號）：檢視時略過，避免堆在欄尾
                continue;
            }
            if (col < 0) {
                col = group == null ? 0 : current;
            }
            if (col == 0) {
                flushColumns(md, group, captions, linker);
                group = null;
                appendBlock(md, block, captions, linker);
                continue;
            }
            if (group == null) {
                group = new ArrayList<>();
                for (int i = 0; i < count; i++) {
                    group.add(new ArrayList<>());
                }
            }
            current = col;
            group.get(col - 1).add(block);
        }
        flushColumns(md, group, captions, linker);
    }

    private static void flushColumns(StringBuilder md, List<List<Block>> group, Set<String> captions,
                                     ImageLinker linker) {
        if (group == null) {
            return;
        }
        ensureBlankLine(md);
        md.append("<!-- columns ").append(group.size()).append(" -->\n\n");
        for (int i = 0; i < group.size(); i++) {
            ensureBlankLine(md);
            md.append("<!-- column ").append(i + 1).append(" -->\n\n");
            for (Block b : group.get(i)) {
                appendBlock(md, b, captions, linker);
            }
        }
        ensureBlankLine(md);
        md.append("<!-- /columns -->\n\n");
    }

    /** 本頁表格與圖片的 caption，用來略過重複的 CAPTION 文字區塊。 */
    private static Set<String> captionsOf(Page page) {
        Set<String> captions = new HashSet<>();
        for (Block block : page.blocks()) {
            String caption = switch (block) {
                case TableBlock t -> t.caption();
                case ImageBlock i -> i.caption();
                case TextBlock ignored -> null;
            };
            if (caption != null && !caption.isBlank()) {
                captions.add(caption.strip());
            }
        }
        return captions;
    }

    private static void appendText(StringBuilder md, TextBlock block, Set<String> captions) {
        String text = block.text() == null ? "" : block.text().strip();
        if (text.isEmpty()) {
            return;
        }
        TextRole role = block.role();
        if (role == TextRole.CAPTION && captions.contains(text)) {
            return;
        }
        switch (role) {
            case TITLE -> md.append("# ").append(oneLine(text)).append("\n\n");
            case SECTION_HEADER -> md.append("#".repeat(headingDepth(block.level()))).append(' ')
                    .append(oneLine(text)).append("\n\n");
            case LIST_ITEM -> md.append("- ").append(oneLine(text)).append('\n');
            case FORMULA -> md.append("$$\n").append(text).append("\n$$\n\n");
            case CODE -> md.append("```\n").append(text).append("\n```\n\n");
            // 段落內的換行（還原的逐列清單）用硬換行保留
            default -> md.append(text.replace("\n", "  \n")).append("\n\n");
        }
    }

    /** SECTION_HEADER 層級 → # 數量：層級 n 用 n+1 個，無層級用 2 個，上限 6。 */
    private static int headingDepth(Integer level) {
        if (level == null || level < 1) {
            return 2;
        }
        return Math.min(level + 1, 6);
    }

    /**
     * 單一表格轉 MD（表名粗體 + GFM 或 HTML 表格），與整份輸出的格式一致。切塊時每個表格自成一塊用。
     */
    public static String renderTable(TableBlock table) {
        StringBuilder md = new StringBuilder();
        appendTable(md, table);
        return md.toString();
    }

    private static void appendTable(StringBuilder md, TableBlock table) {
        // 列表項目後要空行，避免表格被併進清單
        ensureBlankLine(md);
        if (table.caption() != null && !table.caption().isBlank()) {
            md.append("**").append(oneLine(table.caption().strip())).append("**\n\n");
        }
        if (table.numRows() == 0 || table.numCols() == 0) {
            return;
        }
        boolean merged = table.cells().stream().anyMatch(c -> c.rowSpan() > 1 || c.colSpan() > 1);
        if (merged) {
            appendHtmlTable(md, table);
            return;
        }
        String[][] grid = table.grid();
        appendRow(md, grid[0]);
        md.append('|').append(" --- |".repeat(table.numCols())).append('\n');
        for (int r = 1; r < grid.length; r++) {
            appendRow(md, grid[r]);
        }
        md.append('\n');
    }

    /**
     * 有合併儲存格的表格輸出成 HTML。整張表是一個連續的 HTML 區塊（CommonMark 遇空行即結束 HTML 區塊），
     * 欄標題用 th，文字跳脫 HTML、換行改 br。
     */
    private static void appendHtmlTable(StringBuilder md, TableBlock table) {
        md.append("<table>\n");
        for (int r = 0; r < table.numRows(); r++) {
            final int row = r;
            List<TableCell> cells = table.cells().stream().filter(c -> c.row() == row)
                    .sorted(Comparator.comparingInt(TableCell::col)).toList();
            if (cells.isEmpty()) {
                // 整列都被上方 rowspan 覆蓋時仍要輸出 tr，列數才對得上
                md.append("<tr></tr>\n");
                continue;
            }
            md.append("<tr>");
            for (TableCell c : cells) {
                String tag = c.columnHeader() ? "th" : "td";
                md.append('<').append(tag);
                if (c.rowSpan() > 1) {
                    md.append(" rowspan=\"").append(c.rowSpan()).append('"');
                }
                if (c.colSpan() > 1) {
                    md.append(" colspan=\"").append(c.colSpan()).append('"');
                }
                md.append('>').append(htmlText(c.text())).append("</").append(tag).append('>');
            }
            md.append("</tr>\n");
        }
        md.append("</table>\n\n");
    }

    /** HTML 儲存格文字：跳脫 & < > "，換行改 br。 */
    private static String htmlText(String text) {
        return text.strip().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("\r\n", "<br>").replace("\n", "<br>");
    }

    private static void appendRow(StringBuilder md, String[] row) {
        md.append('|');
        for (String cell : row) {
            md.append(' ').append(cell(cell)).append(" |");
        }
        md.append('\n');
    }

    /** 儲存格文字：跳脫 |、換行改 <br>（GFM 表格儲存格不能跨行）。 */
    private static String cell(String text) {
        return text.strip().replace("|", "\\|").replace("\r\n", "<br>").replace("\n", "<br>");
    }

    private static void appendImage(StringBuilder md, ImageBlock image, ImageLinker linker) {
        ensureBlankLine(md);
        String caption = image.caption() == null ? "" : oneLine(image.caption().strip());
        md.append("![").append(caption.replace("]", "\\]")).append("](").append(linker.link(image)).append(")\n\n");
        if (!caption.isEmpty()) {
            md.append('*').append(caption).append("*\n\n");
        }
    }

    /** 標題、清單等單行結構內的換行改成空白。 */
    private static String oneLine(String text) {
        return text.replace("\r\n", " ").replace('\n', ' ');
    }

    /** 確保前面是空行（區塊元素之間需要空行分隔）。 */
    private static void ensureBlankLine(StringBuilder md) {
        if (md.length() > 0 && !md.toString().endsWith("\n\n")) {
            md.append('\n');
        }
    }
}
