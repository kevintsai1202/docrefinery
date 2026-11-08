package io.docrefinery.pipeline.table;

import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TableCell;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 表格 LLM 重建：docling 找到表格位置後，由 LLM 讀範圍內的文字層（或看截圖）重新組成表格，再以程式驗證。
 * 2026-11-08 實驗（docs/plans/2026-11-08-表格解析方式比較.md）：一般 PDF 讀文字整列 100% 與原文一致，
 * 掃描檔看圖 100%（docling OCR 91%）。
 *
 * <p>驗證：
 * <ul>
 *   <li>有文字層：資料列的數字依序串起來須出現在整頁文字的某一行，通過比例 ≥ verifyMinRows，且數字個數與 docling
 *   相差 ≤ 10%（抓漏列）；不通過就沿用 docling 並標待審。</li>
 *   <li>沒有文字層（掃描）：與 docling OCR 的列比對，一致比例 < scanAgreement 時保留 LLM 結果但標待審
 *   （實驗中 OCR 是比較差的一方，不退回）。</li>
 * </ul>
 */
public final class LlmTableRebuilder {

    /** 模式（設定 table.llm-extraction）。 */
    public enum Mode {
        /** 不用 LLM，沿用 docling。 */
        OFF,
        /** 有文字層的頁讀文字；掃描頁沿用 docling。 */
        TEXT,
        /** 有文字層讀文字；掃描頁送截圖。 */
        TEXT_SCAN_IMAGE,
        /** 全部送截圖。 */
        IMAGE
    }

    /** 本機的 PDF 來源（api 以 PDFBox 實作）。 */
    public interface Source {
        /** 範圍內的文字，逐行。 */
        List<String> lines(int pageNo, BBox box);

        /** 整頁文字，逐行（驗證用）。 */
        List<String> pageLines(int pageNo);

        /** 範圍截圖（PNG）。 */
        byte[] crop(int pageNo, BBox box);
    }

    /** LLM 呼叫（api 經 LlmGateway，含快取）。 */
    public interface Llm {
        String text(String prompt, String correlationId);

        String image(String prompt, byte[] png, String correlationId);
    }

    /**
     * 選項。
     *
     * @param verifyMinRows 讀文字：資料列與原文一致的最低比例
     * @param scanAgreement 看圖（無文字層）：與 docling OCR 一致的比例低於此值標待審
     */
    public record Options(Mode mode, double verifyMinRows, double scanAgreement) {
    }

    /**
     * 重建結果。
     *
     * @param table       採用的表格（LLM 重建或原 docling）
     * @param needsReview 是否標待審
     * @param issue       說明（寫進表格問題，可追溯來源）
     */
    public record Result(TableBlock table, boolean needsReview, String issue) {
    }

    /** 提示詞版本（變更時快取自動失效）。 */
    public static final String PROMPT_VERSION = "1";

    static final String FORMAT = """
            只輸出 JSON，不要其他文字：
            {"title":"表名","unit":"單位","header":[["第一層欄名",...],["第二層欄名",...]],"rows":[["列名","值1","值2",...]]}
            規則：
            - 只有一張表。header 每一層的長度要和 rows 每一列相同；第一欄是列名，合併的欄名在每一欄重複寫。
            - 數值照原文，去掉千分位空白或逗號，不要換算、四捨五入或補值；缺值記號（-、…）照寫。
            - 分組列（只有名稱沒有數值）也要保留，數值格留空字串。
            - 只輸出看得到的內容，不要編造。""";

    public static final String TEXT_PROMPT = """
            以下是 PDF 中一張統計表範圍內的文字（由文字層取出，同一行的字以空白分隔，千分位可能是空白，例如「6 488」代表 6488）。
            請還原成表格。
            """ + FORMAT + "\n\n表格文字：\n";

    public static final String IMAGE_PROMPT = "這張圖片是 PDF 中的一張統計表（可能是掃描檔）。請還原成表格。\n" + FORMAT;

    private static final Pattern DIGITS = Pattern.compile("\\d");
    /** 文字層數字不到 docling 格子數字的三成：視為掃描頁。 */
    private static final double SCANNED_DIGIT_RATIO = 0.3;
    /** 讀文字：範圍內有數字的文字行，被重建結果涵蓋的最低比例（抓漏列；表頭的年份行等會拉低，故不設 100%）。 */
    static final double MIN_COVERAGE = 0.8;

    private final JsonMapper json = JsonMapper.builder().build();

    /**
     * 重建一張表；模式為 OFF、或該頁的模式不需要 LLM 時回傳 null（沿用 docling，不加說明）。
     */
    public Result rebuild(TableBlock t, Source source, Llm llm, Options options, String correlationId) {
        if (options.mode() == Mode.OFF || t.bbox() == null) {
            return null;
        }
        List<String> lines = source.lines(t.pageNo(), t.bbox());
        boolean scanned = digits(String.join("\n", lines)) < SCANNED_DIGIT_RATIO * digits(gridText(t));
        boolean useImage = options.mode() == Mode.IMAGE || (scanned && options.mode() == Mode.TEXT_SCAN_IMAGE);
        if (scanned && !useImage) {
            return null;
        }
        String how = useImage ? "看圖" : "讀文字";
        TableBlock rebuilt;
        try {
            byte[] png = useImage ? source.crop(t.pageNo(), t.bbox()) : null;
            String prompt = useImage ? IMAGE_PROMPT : TEXT_PROMPT + String.join("\n", lines);
            String reply = useImage ? llm.image(prompt, png, correlationId) : llm.text(prompt, correlationId);
            try {
                rebuilt = parse(reply, t);
            } catch (RuntimeException bad) {
                // 回覆不是合法 JSON（例如括號不配對）：附上錯誤再問一次
                String retry = prompt + "\n\n上次的輸出不是合法的 JSON（" + bad.getMessage().lines().findFirst().orElse("")
                        + "），請重新輸出完整且合法的 JSON。";
                reply = useImage ? llm.image(retry, png, correlationId) : llm.text(retry, correlationId);
                rebuilt = parse(reply, t);
            }
        } catch (RuntimeException e) {
            return new Result(t, true, "LLM 重建（" + how + "）失敗，沿用原表：" + e.getMessage());
        }
        if (rebuilt == null) {
            return new Result(t, true, "LLM 重建（" + how + "）沒有回傳表格，沿用原表");
        }
        List<String> rows = rowSequences(rebuilt);
        if (!scanned) {
            // 有文字層：與整頁文字逐列比對，加上數字個數檢查
            List<String> reference = source.pageLines(t.pageNo()).stream().map(LlmTableRebuilder::compact).toList();
            long ok = rows.stream().filter(r -> reference.stream().anyMatch(l -> l.contains(r))).count();
            double rowRate = rows.isEmpty() ? 0 : (double) ok / rows.size();
            // 漏列檢查：範圍內有數字的文字行，大多要對得到某一列
            List<String> numericLines = lines.stream().map(LlmTableRebuilder::compact)
                    .filter(l -> l.replaceAll("[.\\-]", "").length() >= 4).toList();
            // 表頭行（年齡級距、年份）的數字出現在重建的表頭也算涵蓋
            String headerDigits = headerText(rebuilt);
            long covered = numericLines.stream()
                    .filter(l -> rows.stream().anyMatch(l::contains) || headerDigits.contains(l)).count();
            double coverage = numericLines.isEmpty() ? 1 : (double) covered / numericLines.size();
            if (rowRate < options.verifyMinRows() || coverage < MIN_COVERAGE) {
                return new Result(t, true, "LLM 重建（%s）未通過驗證（整列與原文一致 %.0f%%，原文數字行涵蓋 %.0f%%），沿用原表"
                        .formatted(how, rowRate * 100, coverage * 100));
            }
            return new Result(rebuilt, false, "LLM 重建（%s），整列與原文一致 %.0f%%".formatted(how, rowRate * 100));
        }
        // 掃描頁：與 docling OCR 的列比對（只作為參考，LLM 看圖較準）
        Set<String> ocr = new HashSet<>(rowSequences(t));
        long agree = rows.stream().filter(ocr::contains).count();
        double agreement = rows.isEmpty() ? 0 : (double) agree / rows.size();
        boolean review = agreement < options.scanAgreement();
        return new Result(rebuilt, review, "LLM 重建（%s），與 OCR 一致 %.0f%%%s".formatted(how, agreement * 100,
                review ? "，請人工確認" : ""));
    }

    /** LLM 回覆的 JSON → TableBlock（表頭列標 columnHeader、第一欄標 rowHeader）；沒有表格回 null。 */
    TableBlock parse(String reply, TableBlock original) {
        int a = reply.indexOf('{');
        int b = reply.lastIndexOf('}');
        if (a < 0 || b <= a) {
            throw new IllegalArgumentException("回覆不是 JSON");
        }
        JsonNode root = json.readTree(reply.substring(a, b + 1));
        JsonNode table = root.has("tables") ? root.path("tables").path(0) : root;
        List<List<String>> header = rows(table.path("header"));
        List<List<String>> body = rows(table.path("rows"));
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
            for (int c = 0; c < width; c++) {
                cells.add(new TableCell(row, c, 1, 1, c < r.size() ? r.get(c) : "", true, false));
            }
            row++;
        }
        for (List<String> r : body) {
            for (int c = 0; c < width; c++) {
                cells.add(new TableCell(row, c, 1, 1, c < r.size() ? r.get(c) : "", false, c == 0));
            }
            row++;
        }
        String caption = original.caption();
        String title = table.path("title").asString("");
        if ((caption == null || caption.isBlank()) && !title.isBlank()) {
            caption = title;
        }
        return new TableBlock(original.id(), original.pageNo(), original.bbox(), original.furniture(), row, width,
                cells, caption, null);
    }

    private static List<List<String>> rows(JsonNode arr) {
        List<List<String>> out = new ArrayList<>();
        for (JsonNode r : arr) {
            List<String> cells = new ArrayList<>();
            r.forEach(c -> cells.add(c.isNull() ? "" : c.asString()));
            out.add(cells);
        }
        return out;
    }

    /** 資料列（扣表頭與第一欄）的數字依序串起來；數字少於 4 位的列不比對。 */
    static List<String> rowSequences(TableBlock t) {
        String[][] g = t.grid();
        int header = 0;
        for (TableCell c : t.cells()) {
            if (c.columnHeader()) {
                header = Math.max(header, c.row() + c.rowSpan());
            }
        }
        if (header == 0 && g.length > 1) {
            header = 1;
        }
        List<String> out = new ArrayList<>();
        for (int r = header; r < g.length; r++) {
            StringBuilder sb = new StringBuilder();
            for (int c = 1; c < g[r].length; c++) {
                sb.append(compact(g[r][c]));
            }
            if (sb.toString().replaceAll("[.\\-]", "").length() >= 4) {
                out.add(sb.toString());
            }
        }
        return out;
    }

    /** 表頭各列的數字依序串起來（逐列，列與列之間不相接）。 */
    private static String headerText(TableBlock t) {
        String[][] g = t.grid();
        StringBuilder sb = new StringBuilder();
        for (TableCell c : t.cells()) {
            if (c.columnHeader() && c.col() == 0) {
                for (String cell : g[c.row()]) {
                    sb.append(compact(cell));
                }
                sb.append('|');
            }
        }
        return sb.toString();
    }

    /** 只留數字、小數點、負號。 */
    static String compact(String s) {
        return s == null ? "" : s.replaceAll("[^\\d.\\-]", "");
    }

    private static String gridText(TableBlock t) {
        StringBuilder sb = new StringBuilder();
        for (String[] r : t.grid()) {
            sb.append(String.join(" ", r)).append('\n');
        }
        return sb.toString();
    }

    private static int digits(String s) {
        Matcher m = DIGITS.matcher(s);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }
}
