package io.docrefinery.pipeline.table.meta;

import io.docrefinery.core.doc.Block;
import io.docrefinery.core.doc.Page;
import io.docrefinery.core.doc.TextBlock;
import io.docrefinery.core.doc.UnifiedDoc;
import io.docrefinery.pipeline.table.TableNumbers;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 文件層 metadata（P2-2）：從前幾頁（封面、版權頁）以規則抽出表名、發行機關、出版日期、資料期間、地區。
 * 規則（正規表示式）來自設定頁的表格規則 {@code documentMetadata}，第 1 群組為值。抽不到的欄位留空，
 * 之後可再交給 LLM 補（每個欄位記錄來源與原文片段，方便核對）。
 *
 * <p>地區：專案縣市維度的標準值與同義詞，出現在表名或發行機關中（「臺中市政府主計處」→ 臺中市）；全國性報告為空。
 */
public final class DocumentMetadataExtractor {

    /** 讀前幾頁。 */
    static final int PAGES = 3;

    /**
     * 抽取結果。
     *
     * @param title       文件標題
     * @param publisher   發行機關
     * @param publishDate 出版日期（YYYY-MM）
     * @param period      資料期間（西元年或 YYYY-MM）
     * @param region      地區（縣市標準值）
     * @param evidence    欄位 → 原文片段（來源都是規則）
     */
    public record Metadata(String title, String publisher, String publishDate, String period, String region,
                           Map<String, String> evidence) {
    }

    private DocumentMetadataExtractor() {
    }

    /**
     * @param doc      解析結果
     * @param patterns 欄位（title、publisher、publishDate、period）→ 正規表示式清單（依序，前面優先）
     * @param regions  縣市的寫法（標準值與同義詞）→ 標準值
     */
    public static Metadata extract(UnifiedDoc doc, Map<String, List<String>> patterns, Map<String, String> regions) {
        String text = frontText(doc);
        Map<String, String> evidence = new LinkedHashMap<>();
        String title = first(text, patterns.get("title"), "title", evidence);
        String publisher = first(text, patterns.get("publisher"), "publisher", evidence);
        String publishRaw = first(text, patterns.get("publishDate"), "publishDate", evidence);
        String periodRaw = first(text, patterns.get("period"), "period", evidence);
        String publishDate = publishRaw == null ? null : TableNumbers.period(publishRaw);
        String period = periodRaw == null ? null : TableNumbers.period(periodRaw);
        String region = null;
        String scope = (title == null ? "" : title) + " " + (publisher == null ? "" : publisher);
        // 長的寫法先比（「臺中市政府」先於「中市」）
        for (String alias : regions.keySet().stream().sorted((x, y) -> y.length() - x.length()).toList()) {
            if (alias.length() >= 2 && scope.contains(alias)) {
                region = regions.get(alias);
                evidence.put("region", alias);
                break;
            }
        }
        return new Metadata(title, publisher, publishDate, period, region, evidence);
    }

    /** 前幾頁的文字（不含頁首頁尾），空白正規化。 */
    static String frontText(UnifiedDoc doc) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Page page : doc.pages()) {
            if (n++ >= PAGES) {
                break;
            }
            for (Block b : page.blocks()) {
                if (b instanceof TextBlock t && !t.furniture() && t.text() != null) {
                    sb.append(t.text().strip()).append('\n');
                }
            }
        }
        return TableNumbers.halfWidth(sb.toString()).replaceAll("[ \\t]+", " ");
    }

    private static String first(String text, List<String> regexes, String field, Map<String, String> evidence) {
        if (regexes == null) {
            return null;
        }
        for (String r : regexes) {
            Matcher m = Pattern.compile(r).matcher(text);
            if (m.find()) {
                String v = (m.groupCount() >= 1 ? m.group(1) : m.group()).strip().replaceAll("\\s+", " ");
                if (!v.isEmpty()) {
                    evidence.put(field, m.group().strip());
                    return v.length() <= 200 ? v : v.substring(0, 200);
                }
            }
        }
        return null;
    }
}
