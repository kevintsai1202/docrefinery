package io.docrefinery.pipeline.table;

import io.docrefinery.core.doc.BBox;
import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TableBlock;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.core.profile.TableRules;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * M3 表格入庫的確定性主流程：逐一表格找表名與附近文字 → 正規化成一格一筆的事實並驗證 → 分類（規則優先、Jev 補）。
 * 不寫資料庫；結果交給呼叫端寫入 doc_table／table_fact。
 */
public class TableExtractor {

    /** 表格前後各取幾個文字區塊當上下文（表名、單位、註）。 */
    private static final int CONTEXT_BEFORE = 3;
    private static final int CONTEXT_AFTER = 2;
    /** 給 Jev 看的前幾列。 */
    private static final int SAMPLE_ROWS = 6;

    private final TableClassifier classifier;

    public TableExtractor(TableClassifier classifier) {
        this.classifier = classifier;
    }

    /**
     * 一個入庫表格。
     *
     * @param pageNo         頁碼
     * @param blockId        引擎區塊 id（溯源）
     * @param bbox           版面框（溯源）
     * @param title          表名，找不到為 null
     * @param table          正規化結果
     * @param classification 分類結果
     * @param needsReview    是否待人工確認（分類不確定或有驗證問題）
     */
    public record ExtractedTable(int pageNo, String blockId, BBox bbox, String title, NormalizedTable table,
                                 TableClassifier.Result classification, boolean needsReview) {
    }

    /**
     * 抽出整份文件的表格。
     *
     * @param doc             解析結果
     * @param rules           領域的表格規則（沒有規則回傳空清單）
     * @param ruleMinRatio    規則符合比例門檻
     * @param reviewThreshold Jev 信心待審門檻
     * @param correlationId   稽核關聯
     */
    public List<ExtractedTable> extract(UnifiedDoc doc, TableRules rules, double ruleMinRatio, double reviewThreshold,
                                        String correlationId) {
        return extract(doc, rules, ruleMinRatio, reviewThreshold, correlationId, null, null);
    }

    /**
     * 抽出整份文件的表格。
     *
     * @param rebuilder 不為 null 時，每張要處理的表先交給它重建（LLM 讀文字或看圖），回傳 null 表示沿用原表
     * @param charts    不為 null 時，圖片交給它轉成表格（圖表轉數據），不是圖表回傳空清單
     */
    public List<ExtractedTable> extract(UnifiedDoc doc, TableRules rules, double ruleMinRatio, double reviewThreshold,
                                        String correlationId,
                                        java.util.function.Function<TableBlock, LlmTableRebuilder.Result> rebuilder,
                                        java.util.function.Function<io.docrefinery.core.doc.ImageBlock,
                                                List<ChartTableExtractor.Chart>> charts) {
        if (!rules.enabled()) {
            return List.of();
        }
        TableNormalizer normalizer = new TableNormalizer(rules);
        /** 表名樣式（依序，前面優先），不分大小寫。 */
        List<Pattern> titles = rules.titlePatterns().stream()
                .map(p -> Pattern.compile(p, Pattern.CASE_INSENSITIVE)).toList();
        List<ExtractedTable> out = new ArrayList<>();
        /** 前一頁最後一個表格（跨頁對開表的左半頁候選）。 */
        TableBlock prevTable = null;
        int prevPage = -1;
        String prevTitle = null;
        for (Page page : doc.pages()) {
            List<Block> blocks = page.blocks();
            TableBlock lastOnPage = null;
            String lastTitle = null;
            for (int i = 0; i < blocks.size(); i++) {
                if (charts != null && blocks.get(i) instanceof io.docrefinery.core.doc.ImageBlock img) {
                    // 圖表轉數據：每個圖表當成一張表，正規化與分類同一般表格（不參與跨頁補列名）
                    for (ChartTableExtractor.Chart chart : charts.apply(img)) {
                        TableBlock t = chart.table();
                        List<String> context = context(t, blocks, i);
                        String title = t.caption() != null && !t.caption().isBlank() ? t.caption()
                                : title(t, context, titles);
                        NormalizedTable normalized = normalizer.normalize(t, context);
                        List<String> issues = new ArrayList<>(normalized.issues());
                        if (chart.issue() != null) {
                            issues.add(chart.issue());
                        }
                        normalized = new NormalizedTable(normalized.unit(), normalized.headerRows(),
                                normalized.labelCols(), withTitlePeriod(normalized.facts(), title,
                                        (img.caption() == null ? "" : img.caption()) + " "
                                                + String.join(" ", img.innerTexts())),
                                issues);
                        TableClassifier.Result result = classifier.classify(rules,
                                input(title, t, normalized), ruleMinRatio, reviewThreshold, correlationId);
                        boolean review = result.needsReview() || !normalized.issues().isEmpty();
                        out.add(new ExtractedTable(page.pageNo(), t.id(), t.bbox(), title, normalized, result,
                                review));
                    }
                    continue;
                }
                if (!(blocks.get(i) instanceof TableBlock found) || found.furniture()
                        || isTableOfContents(found.grid())) {
                    continue;
                }
                TableBlock t = found;
                // LLM 重建（設定 table.llm-extraction）：成功時換成重建的表；驗證不過沿用原表並標待審
                String rebuildIssue = null;
                if (rebuilder != null) {
                    LlmTableRebuilder.Result rebuilt = rebuilder.apply(found);
                    if (rebuilt != null) {
                        t = rebuilt.table();
                        if (rebuilt.needsReview()) {
                            rebuildIssue = rebuilt.issue();
                        }
                    }
                }
                List<String> context = context(t, blocks, i);
                String title = title(t, context, titles);
                NormalizedTable normalized = normalizer.normalize(t, context);
                if (rebuildIssue != null) {
                    List<String> issues = new ArrayList<>(normalized.issues());
                    issues.add(rebuildIssue);
                    normalized = new NormalizedTable(normalized.unit(), normalized.headerRows(),
                            normalized.labelCols(), normalized.facts(), issues);
                }
                if (normalized.labelCols() == 0 && prevTable != null && page.pageNo() == prevPage + 1) {
                    // 跨頁對開表的右半頁：沒有列標籤，從前一頁的表格補上後重新正規化
                    String[][] leftGrid = prevTable.grid();
                    int leftHeader = TableNormalizer.headerRows(prevTable, leftGrid);
                    int leftLabels = TableNormalizer.labelCols(leftGrid, leftHeader);
                    CrossPageLabels.Repaired fixed = CrossPageLabels.repair(prevTable, leftHeader, leftLabels, t,
                            normalized.headerRows());
                    if (fixed != null) {
                        NormalizedTable again = normalizer.normalize(fixed.table(), context);
                        List<String> issues = new ArrayList<>(again.issues());
                        issues.add("列標籤取自第 " + prevPage + " 頁（跨頁表格右半頁，補 " + fixed.mapped() + " 列"
                                + (fixed.unresolved() == 0 ? "" : "，" + fixed.unresolved() + " 列對應不確定未補") + "）");
                        normalized = new NormalizedTable(again.unit(), again.headerRows(), again.labelCols(),
                                again.facts(), issues);
                        if (prevTitle != null) {
                            title = prevTitle + "（右半頁）";
                        }
                    }
                }
                lastOnPage = t;
                lastTitle = title;
                TableClassifier.Result result = classifier.classify(rules,
                        input(title, t, normalized), ruleMinRatio, reviewThreshold, correlationId);
                boolean review = result.needsReview() || !normalized.issues().isEmpty();
                out.add(new ExtractedTable(page.pageNo(), t.id(), t.bbox(), title, normalized, result, review));
            }
            if (lastOnPage != null) {
                prevTable = lastOnPage;
                prevPage = page.pageNo();
                prevTitle = lastTitle;
            }
        }
        return out;
    }

    /** 上下文：表名（caption）、表格前面的文字（近到遠）、後面的文字。 */
    private static List<String> context(TableBlock t, List<Block> blocks, int i) {
        List<String> out = new ArrayList<>();
        if (t.caption() != null && !t.caption().isBlank()) {
            out.add(t.caption().strip());
        }
        for (int j = i - 1, n = 0; j >= 0 && n < CONTEXT_BEFORE; j--) {
            if (blocks.get(j) instanceof TextBlock tb && tb.text() != null && !tb.text().isBlank()) {
                out.add(tb.text().strip());
                n++;
            } else if (blocks.get(j) instanceof TableBlock) {
                break;
            }
        }
        for (int j = i + 1, n = 0; j < blocks.size() && n < CONTEXT_AFTER; j++) {
            if (blocks.get(j) instanceof TextBlock tb && tb.text() != null && !tb.text().isBlank()) {
                out.add(tb.text().strip());
                n++;
            } else if (blocks.get(j) instanceof TableBlock) {
                break;
            }
        }
        return out;
    }

    /** 表名：依規則的表名樣式順序，上下文中第一個符合的文字；都沒有就用 caption。 */
    /**
     * 圖表的期間：欄列標籤都沒有期間時，取圖表標題（其次圖說與圖內文字，例如圓餅圖旁的「民國114年10月」）的期間（例如「113年10月」→ 2024-10），整張圖表共用。
     * 標籤本身有期間（時間序列圖）時不動。
     */
    static List<NormalizedFact> withTitlePeriod(List<NormalizedFact> facts, String title, String caption) {
        if (facts.stream().anyMatch(f -> f.period() != null)) {
            return facts;
        }
        String period = title == null ? null : TableNumbers.period(title);
        if (period == null && caption != null) {
            period = TableNumbers.period(caption);
        }
        if (period == null) {
            return facts;
        }
        String p = period;
        return facts.stream().map(f -> new NormalizedFact(f.row(), f.col(), f.rowLabels(), f.colLabels(), p, f.unit(),
                f.value(), f.raw(), f.valid(), f.issue())).toList();
    }

    /** 目錄的點線（引導線）：連續 5 個以上的點、全形點或刪節號。 */
    private static final Pattern LEADER = Pattern.compile("[.．…·]{5,}|…{2,}");

    /**
     * 是否為目錄頁：過半的非空列有點線（章節名 ……… 頁碼）。引擎常把目錄當成表格，入庫會產生頁碼當數值的假資料。
     *
     * @param grid 表格儲存格
     */
    static boolean isTableOfContents(String[][] grid) {
        int rows = 0;
        int leaders = 0;
        for (String[] row : grid) {
            boolean any = false;
            boolean leader = false;
            for (String cell : row) {
                if (cell != null && !cell.isBlank()) {
                    any = true;
                    leader |= LEADER.matcher(cell).find();
                }
            }
            if (any) {
                rows++;
                if (leader) {
                    leaders++;
                }
            }
        }
        return rows >= 2 && leaders * 2 > rows;
    }

    private static String title(TableBlock t, List<String> context, List<Pattern> titles) {
        for (Pattern p : titles) {
            for (String s : context) {
                if (p.matcher(TableNumbers.halfWidth(s)).find()) {
                    return s.length() <= 300 ? s : s.substring(0, 300);
                }
            }
        }
        return t.caption() == null || t.caption().isBlank() ? null : t.caption().strip();
    }

    /** 分類輸入：列標籤（含分組）、欄標籤（攤平去重）、前幾列文字。 */
    private static TableClassifier.Input input(String title, TableBlock t, NormalizedTable n) {
        Set<String> rows = new LinkedHashSet<>();
        Set<String> cols = new LinkedHashSet<>();
        for (NormalizedFact f : n.facts()) {
            rows.addAll(f.rowLabels());
            cols.addAll(f.colLabels());
        }
        String[][] grid = t.grid();
        StringBuilder sample = new StringBuilder();
        for (int r = 0; r < Math.min(SAMPLE_ROWS, grid.length); r++) {
            sample.append(String.join(" | ", grid[r])).append('\n');
        }
        return new TableClassifier.Input(title, List.copyOf(rows), List.copyOf(cols), sample.toString().strip());
    }
}
