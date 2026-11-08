package io.docrefinery.api.agent;

import io.docrefinery.mcp.agent.QueryModels.Clarification;
import io.docrefinery.mcp.agent.QueryModels.QuestionType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 查詢 agent 的反問條件（不碰資料庫，資料由呼叫端查好傳入）：
 * <ol>
 *   <li>期間：問題沒指明期間、資料有兩個以上年度時問。</li>
 *   <li>設定的維度（{@code query.clarify-dimensions}，預設地區）：問題類型是查數字或趨勢、問題沒提到任何值或同義詞、
 *   資料只有各縣市（沒有全國值）且兩種以上時問。有全國值時不問，查詢預設只用全國（使用者 2026-11-08 選定）。</li>
 * </ol>
 * 一次只問一個條件。回答對應回維度標準值，查表格事實時當篩選（{@link #filters}）。
 */
public final class ConditionClarifier {

    /** 篩選「沒有此維度」（全國資料）的記號。 */
    public static final String NONE = io.docrefinery.storage.table.FactQueryStore.NO_VALUE;
    /** 選項：全國或不分該維度。 */
    static final String ALL_OPTION = "全國／不分地區";
    /** 選項：各值比較（不篩選）。 */
    static final String COMPARE_OPTION = "各地區比較";
    /** 每次最多列出的值。 */
    static final int MAX_OPTIONS = 6;

    /** 問題已指明期間（年份、近年、歷年…）。 */
    static final Pattern HAS_PERIOD = Pattern.compile(
            "(\\d{2,4}\\s*年|20\\d{2}|19\\d{2}|近\\s*\\d*\\s*年|今年|去年|最新|歷年|趨勢|變化|各年|期間|月)");

    /**
     * 一個維度在專案資料中的分布。
     *
     * @param code      維度代碼（region）
     * @param name      顯示名稱（縣市）
     * @param values    有資料的值（含同義詞與事實筆數）
     * @param noneCount 沒有此維度的事實筆數（全國資料）
     */
    public record Dimension(String code, String name, List<Value> values, long noneCount) {
    }

    /** 維度值：標準值、同義詞、事實筆數。 */
    public record Value(String value, List<String> synonyms, long count) {
    }

    /** 要反問的維度代碼（依序）。 */
    private final List<String> dimensions;

    public ConditionClarifier(List<String> dimensions) {
        this.dimensions = List.copyOf(dimensions);
    }

    /**
     * 缺的條件（一次一個）。
     *
     * @param years 專案資料的年度（西元，新到舊）
     * @param dims  維度代碼 → 分布
     */
    public Optional<Clarification> missing(String question, QuestionType type, Set<String> answered,
                                           List<String> years, Map<String, Dimension> dims) {
        if (!answered.contains("period") && !HAS_PERIOD.matcher(question).find() && years.size() >= 2) {
            // 選項同時寫民國與西元（報告多用民國年）；先給「最新一期」
            List<String> options = new ArrayList<>();
            options.add("最新一期");
            years.stream().limit(5).forEach(y -> options.add("民國 " + (Integer.parseInt(y) - 1911) + " 年（" + y + "）"));
            options.add("各年度（看趨勢）");
            return Optional.of(new Clarification("period", "想看哪一個期間的資料？", options, true));
        }
        if (type != QuestionType.FACT && type != QuestionType.TREND) {
            return Optional.empty();
        }
        for (String code : dimensions) {
            Dimension d = dims.get(code);
            if (answered.contains(code) || d == null || mentions(question, d)) {
                continue;
            }
            // 有全國資料（沒有此維度）時預設用全國、不問；只有各縣市資料且兩種以上才問
            if (d.noneCount() > 0 || d.values().size() < 2) {
                continue;
            }
            List<String> options = new ArrayList<>();
            d.values().stream().sorted(Comparator.comparingLong(Value::count).reversed()).limit(MAX_OPTIONS)
                    .forEach(v -> options.add(v.value()));
            options.add(COMPARE_OPTION);
            return Optional.of(new Clarification(code, "想看哪個" + d.name() + "的資料？", options, true));
        }
        return Optional.empty();
    }

    /**
     * 回答 → 表格事實的維度篩選。「全國／不分地區」→ {@link #NONE}；「各地區比較」或對不到 → 不篩選。
     * 沒回答、問題也沒提到此維度，而資料有全國值時，預設只用全國（{@link #NONE}）。
     */
    public Map<String, List<String>> filters(String question, Map<String, String> answers,
                                             Map<String, Dimension> dims) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        Map<String, String> given = answers == null ? Map.of() : answers;
        dims.forEach((code, d) -> {
            if (!given.containsKey(code) && d.noneCount() > 0 && !mentions(question, d)) {
                out.put(code, List.of(NONE));
            }
        });
        given.forEach((code, answer) -> {
            Dimension d = dims.get(code);
            if (d == null || answer == null || answer.isBlank() || COMPARE_OPTION.equals(answer)) {
                return;
            }
            if (ALL_OPTION.equals(answer)) {
                out.put(code, List.of(NONE));
                return;
            }
            String a = answer.strip();
            d.values().stream().filter(v -> v.value().equals(a) || v.synonyms().contains(a)
                            || a.contains(v.value()) || v.synonyms().stream().anyMatch(a::contains))
                    .findFirst().ifPresent(v -> out.put(code, List.of(v.value())));
        });
        return out;
    }

    /** 問題是否提到此維度的任一值或同義詞。 */
    private static boolean mentions(String question, Dimension d) {
        return d.values().stream().anyMatch(v -> question.contains(v.value())
                || v.synonyms().stream().anyMatch(s -> !s.isBlank() && question.contains(s)));
    }
}
