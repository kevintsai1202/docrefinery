package io.docrefinery.pipeline.table;

import io.docrefinery.core.profile.TableRules;
import io.docrefinery.core.profile.TableType;
import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 表格分類：先用領域設定的規則（列標籤樣式、關鍵字、欄標籤樣式），規則判斷不了再問 Jev（Choice）。
 * 規則可重現、不花錢；Jev 處理規則沒涵蓋的版面。沒有 Jev 或呼叫失敗時標為待審，不讓整份失敗。
 */
public class TableClassifier {

    /** Jev 選項：不是統計數據表。 */
    public static final String NOT_STATISTICAL = "non-statistical";

    /** 分類結果的來源。 */
    public enum Source { RULE, JEV, NONE }

    /**
     * 分類結果。
     *
     * @param typeId      類型代號；判斷不了為 null
     * @param source      判斷來源
     * @param confidence  規則為符合比例、Jev 為分布集中度；NONE 為 0
     * @param needsReview 是否待人工確認（Jev 信心低、判斷不了）
     */
    public record Result(String typeId, Source source, double confidence, boolean needsReview) {
    }

    /**
     * 分類輸入。
     *
     * @param title     表名
     * @param rowLabels 列標籤（含分組）
     * @param colLabels 欄標籤（攤平）
     * @param sample    前幾列的文字（給 Jev 看）
     */
    public record Input(String title, List<String> rowLabels, List<String> colLabels, String sample) {
    }

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(TableClassifier.class);

    private final JevClient jev;

    /**
     * @param jev 可為 null（只用規則）
     */
    public TableClassifier(JevClient jev) {
        this.jev = jev;
    }

    /**
     * @param rules           領域的表格規則
     * @param input           表格摘要
     * @param ruleMinRatio    規則符合比例門檻（0..1）
     * @param reviewThreshold Jev 信心低於此值待審
     * @param correlationId   稽核關聯
     */
    public Result classify(TableRules rules, Input input, double ruleMinRatio, double reviewThreshold,
                           String correlationId) {
        Result byRule = byRules(rules.types(), input, ruleMinRatio);
        if (byRule != null) {
            return byRule;
        }
        if (jev == null) {
            return new Result(null, Source.NONE, 0, true);
        }
        try {
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("title", input.title() == null ? "" : input.title());
            state.put("column_headers", input.colLabels().stream().limit(30).toList());
            state.put("row_labels", input.rowLabels().stream().limit(40).toList());
            state.put("sample_rows", input.sample());
            Map<String, JevAnswer> answers = jev.ask("classify-table", state, Map.of("type", question(rules)),
                    correlationId);
            if (answers.get("type") instanceof JevAnswer.Choice choice) {
                return new Result(choice.choice(), Source.JEV, choice.confidence(),
                        choice.confidence() < reviewThreshold);
            }
        } catch (RuntimeException e) {
            // 分類失敗不影響入庫：標待審
            LOG.warn("表格分類呼叫 Jev 失敗，標待審（表名：{}）：{}", input.title(), e.toString());
        }
        return new Result(null, Source.NONE, 0, true);
    }

    /** 規則：每種類型取列樣式、關鍵字、欄樣式中最高的符合比例；最高者達門檻才採用。 */
    static Result byRules(List<TableType> types, Input input, double minRatio) {
        String best = null;
        double bestScore = 0;
        for (TableType t : types) {
            double score = 0;
            if (t.rowPattern() != null) {
                Pattern p = Pattern.compile(t.rowPattern());
                score = Math.max(score, ratio(input.rowLabels(), s -> p.matcher(TableNumbers.halfWidth(s)).find()));
            }
            if (!t.rowKeywords().isEmpty()) {
                score = Math.max(score, ratio(input.rowLabels(),
                        s -> t.rowKeywords().stream().anyMatch(k -> s.replace(" ", "").contains(k))));
            }
            if (t.headerPattern() != null) {
                Pattern p = Pattern.compile(t.headerPattern());
                score = Math.max(score, ratio(input.colLabels(), s -> p.matcher(TableNumbers.halfWidth(s)).find()));
            }
            if (score > bestScore) {
                bestScore = score;
                best = t.id();
            }
        }
        return best != null && bestScore >= minRatio ? new Result(best, Source.RULE, bestScore, false) : null;
    }

    private static double ratio(List<String> labels, java.util.function.Predicate<String> match) {
        List<String> nonEmpty = labels.stream().filter(s -> s != null && !s.isBlank()).toList();
        if (nonEmpty.isEmpty()) {
            return 0;
        }
        return (double) nonEmpty.stream().filter(match).count() / nonEmpty.size();
    }

    /** Choice 選項：各類型（名稱＋說明）與「不是統計數據表」。 */
    private static JevQuestion question(TableRules rules) {
        Map<String, String> criteria = new LinkedHashMap<>();
        for (TableType t : rules.types()) {
            criteria.put(t.id(), t.name() + (t.description() == null ? "" : "：" + t.description()));
        }
        criteria.put(NOT_STATISTICAL, "不是統計數據表：目次、問卷題目、名詞說明等文字排成表格的形式");
        return new JevQuestion.Choice(
                "這個表格（表名 `title`、欄標題 `column_headers`、列標籤 `row_labels`、前幾列 `sample_rows`）屬於哪一種統計表？"
                        + "依列與欄的組成判斷。", criteria);
    }
}
