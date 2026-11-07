package io.docrefinery.pipeline.table.align;

import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import io.docrefinery.storage.schema.CategoryRow;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 表格歸到專案的表格種類（M3 階段 B），一份文件一起判斷：
 * <ol>
 *   <li>關鍵字：只比對表名與附近文字（不比對列欄標籤：幾乎每張表都有「男、女」，會全被歸到「性別勞動」）；</li>
 *   <li>同文件沿用：表名沒有命中的表格，沿用同文件中關鍵字命中最多的種類（一份報告通常同一主題）；</li>
 *   <li>都沒有才問 Jev（Choice：各種類＋「不屬於任何種類」），信心低標待審。</li>
 * </ol>
 */
public class TableCategorizer {

    private static final Logger LOG = LoggerFactory.getLogger(TableCategorizer.class);
    /** Jev 選項：不屬於任何種類。 */
    public static final String NONE_OF_THEM = "none";

    /**
     * 一個表格的分類輸入。
     *
     * @param title  表名（可為 null）
     * @param sample 表頭與前幾列標籤（給 Jev 看）
     */
    public record Input(String title, String sample) {
    }

    /**
     * 分類結果。
     *
     * @param code       種類代碼；判斷不了為 null
     * @param source     RULE／DOCUMENT／JEV／NONE
     * @param confidence 規則為 1、沿用為文件內占比、Jev 為信心
     * @param review     是否待審
     */
    public record Result(String code, String source, double confidence, boolean review) {
    }

    private final JevClient jev;

    /**
     * @param jev 可為 null（只用關鍵字與同文件沿用）
     */
    public TableCategorizer(JevClient jev) {
        this.jev = jev;
    }

    /**
     * 分類一份文件的所有表格。
     *
     * @param tables          表格（依序）
     * @param categories      專案的表格種類
     * @param reviewThreshold Jev 信心低於此值待審
     * @param correlationId   稽核關聯
     * @return 與 tables 同順序的結果
     */
    public List<Result> categorize(List<Input> tables, List<CategoryRow> categories, double reviewThreshold,
                                   String correlationId) {
        List<Result> out = new ArrayList<>();
        if (categories.isEmpty()) {
            tables.forEach(t -> out.add(new Result(null, "NONE", 0, false)));
            return out;
        }
        Map<String, Integer> votes = new HashMap<>();
        List<String> byKeyword = new ArrayList<>();
        for (Input t : tables) {
            String code = byKeyword(t.title(), categories);
            byKeyword.add(code);
            if (code != null) {
                votes.merge(code, 1, Integer::sum);
            }
        }
        String majority = votes.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey)
                .orElse(null);
        int hits = votes.values().stream().mapToInt(Integer::intValue).sum();
        for (int i = 0; i < tables.size(); i++) {
            if (byKeyword.get(i) != null) {
                out.add(new Result(byKeyword.get(i), "RULE", 1.0, false));
            } else if (majority != null) {
                out.add(new Result(majority, "DOCUMENT", (double) votes.get(majority) / hits, false));
            } else {
                out.add(askJev(tables.get(i), categories, reviewThreshold, correlationId));
            }
        }
        return out;
    }

    /** 表名命中關鍵字最多的種類；沒有命中回傳 null。 */
    static String byKeyword(String title, List<CategoryRow> categories) {
        if (title == null || title.isBlank()) {
            return null;
        }
        String key = LabelKey.of(title);
        String best = null;
        int bestHits = 0;
        for (CategoryRow c : categories) {
            int n = 0;
            for (String k : c.keywords()) {
                String kk = LabelKey.of(k);
                if (!kk.isEmpty() && key.contains(kk)) {
                    n++;
                }
            }
            if (n > bestHits) {
                bestHits = n;
                best = c.code();
            }
        }
        return best;
    }

    private Result askJev(Input t, List<CategoryRow> categories, double reviewThreshold, String correlationId) {
        if (jev == null) {
            return new Result(null, "NONE", 0, true);
        }
        Map<String, String> criteria = new LinkedHashMap<>();
        for (CategoryRow c : categories) {
            criteria.put(c.code(), c.name() + (c.description() == null ? "" : "：" + c.description()));
        }
        criteria.put(NONE_OF_THEM, "不屬於以上任何種類");
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("title", t.title() == null ? "" : t.title());
        state.put("headers_and_labels", t.sample());
        try {
            Map<String, JevAnswer> answers = jev.ask("categorize-table", state, Map.of("category",
                    new JevQuestion.Choice("這個統計表（表名 `title`，表頭與列標籤 `headers_and_labels`）屬於哪一種主題的表格？",
                            criteria)), correlationId);
            if (answers.get("category") instanceof JevAnswer.Choice c) {
                boolean none = NONE_OF_THEM.equals(c.choice());
                return new Result(none ? null : c.choice(), "JEV", c.confidence(),
                        none || c.confidence() < reviewThreshold);
            }
        } catch (RuntimeException e) {
            LOG.warn("表格種類呼叫 Jev 失敗，標待審（表名：{}）：{}", t.title(), e.toString());
        }
        return new Result(null, "NONE", 0, true);
    }
}
