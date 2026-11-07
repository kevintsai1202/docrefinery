package io.docrefinery.pipeline.table.query;

import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 指標選擇（查詢前先確認要查哪個指標）：
 * <ol>
 *   <li>撈候選：專案的指標清單依「與問題的字元重疊」排序取前 N 個（確定性、零成本）；</li>
 *   <li>Jev 打分：每個候選一題是非題「這個指標是否在回答這個問題」，平行送出；</li>
 *   <li>決定：最高分達門檻且領先第二名一段才自動採用，否則交給使用者（或呼叫端的 AI）選。</li>
 * </ol>
 * 沒有 Jev 時只用字元重疊排序，一律不自動採用（除非只有一個候選）。
 */
public class IndicatorResolver {

    private static final Logger LOG = LoggerFactory.getLogger(IndicatorResolver.class);

    /**
     * 一個指標候選（來自已入庫的事實）。
     *
     * @param indicator 指標名稱
     * @param category  表格種類代碼
     * @param title     代表性表名（給 Jev 看上下文）
     * @param facts     事實數
     */
    public record Candidate(String indicator, String category, String title, long facts) {
    }

    /**
     * 評分後的候選。
     *
     * @param candidate 候選
     * @param overlap   與問題的字元重疊分數（0～1）
     * @param score     Jev 相關機率；沒有 Jev 時等於 overlap
     */
    public record Scored(Candidate candidate, double overlap, double score) {
    }

    /**
     * 結果。
     *
     * @param ranked       依分數排序的候選
     * @param chosen       自動採用的候選；需要使用者選時為 null
     * @param autoSelected 是否自動採用
     * @param reason       決定的理由（顯示給使用者或 AI）
     */
    public record Resolution(List<Scored> ranked, Scored chosen, boolean autoSelected, String reason) {
    }

    private final JevClient jev;

    /**
     * @param jev 可為 null（只用字元重疊）
     */
    public IndicatorResolver(JevClient jev) {
        this.jev = jev;
    }

    /**
     * @param question      使用者的問題
     * @param candidates    專案的指標清單（可能很多）
     * @param maxCandidates 送 Jev 的候選數上限
     * @param threshold     自動採用的最低分數
     * @param margin        自動採用時須領先第二名的分數差
     * @param correlationId 稽核關聯
     */
    public Resolution resolve(String question, List<Candidate> candidates, int maxCandidates, double threshold,
                              double margin, String correlationId) {
        List<Scored> pre = new ArrayList<>();
        for (Candidate c : candidates) {
            pre.add(new Scored(c, overlap(question, c.indicator() + " " + (c.title() == null ? "" : c.title())), 0));
        }
        pre.sort(Comparator.comparingDouble(Scored::overlap).reversed()
                .thenComparing(s -> -s.candidate().facts()));
        List<Scored> top = pre.subList(0, Math.min(maxCandidates, pre.size()));
        if (top.isEmpty()) {
            return new Resolution(List.of(), null, false, "專案沒有可用的指標");
        }
        List<Scored> ranked = jev == null ? withOverlapScore(top) : withJevScore(question, top, correlationId);
        ranked.sort(Comparator.comparingDouble(Scored::score).reversed());
        Scored best = ranked.getFirst();
        if (ranked.size() == 1) {
            return new Resolution(ranked, best, true, "只有一個候選指標");
        }
        if (jev == null) {
            return new Resolution(ranked, null, false, "沒有 Jev，請從候選中選擇指標");
        }
        double second = ranked.get(1).score();
        if (best.score() >= threshold && best.score() - second >= margin) {
            return new Resolution(ranked, best, true,
                    "最高分 %.2f，領先第二名 %.2f".formatted(best.score(), best.score() - second));
        }
        return new Resolution(ranked, null, false, best.score() < threshold
                ? "最高分 %.2f 未達門檻 %.2f，請從候選中選擇".formatted(best.score(), threshold)
                : "前兩名分數接近（%.2f、%.2f），請從候選中選擇".formatted(best.score(), second));
    }

    private static List<Scored> withOverlapScore(List<Scored> top) {
        List<Scored> out = new ArrayList<>();
        top.forEach(s -> out.add(new Scored(s.candidate(), s.overlap(), s.overlap())));
        return out;
    }

    /** 每個候選一題是非題，平行送出；任一失敗就退回字元重疊分數（不讓查詢失敗）。 */
    private List<Scored> withJevScore(String question, List<Scored> top, String correlationId) {
        JevQuestion q = new JevQuestion.Noul(
                "統計表的指標 `indicator`（所在表格 `table_title`）是否就是回答 `question` 所需要的數據？",
                "這個指標的數值可以直接回答問題（同一個量，例如問失業率，指標就是失業率）",
                "指標是別的量（只是用字相近、是相關但不同的指標，或只是分類標籤）");
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Double>> futures = new ArrayList<>();
            for (Scored s : top) {
                Map<String, Object> state = new LinkedHashMap<>();
                state.put("question", question);
                state.put("indicator", s.candidate().indicator());
                state.put("table_title", s.candidate().title() == null ? "" : s.candidate().title());
                futures.add(pool.submit(() -> ((JevAnswer.Noul) jev.ask("resolve-indicator", state,
                        Map.of("match", q), correlationId).get("match")).probability()));
            }
            List<Scored> out = new ArrayList<>();
            for (int i = 0; i < top.size(); i++) {
                out.add(new Scored(top.get(i).candidate(), top.get(i).overlap(), futures.get(i).get()));
            }
            return out;
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOG.warn("指標評分呼叫 Jev 失敗，改用字元重疊：{}", e.toString());
            return withOverlapScore(top);
        }
    }

    /** 字元雙字組重疊（Dice）：中文沒有空白，用相鄰兩字比對；去掉空白與標點。 */
    static double overlap(String a, String b) {
        Set<String> x = bigrams(a);
        Set<String> y = bigrams(b);
        if (x.isEmpty() || y.isEmpty()) {
            return 0;
        }
        Set<String> inter = new HashSet<>(x);
        inter.retainAll(y);
        return 2.0 * inter.size() / (x.size() + y.size());
    }

    private static Set<String> bigrams(String s) {
        String t = s == null ? "" : s.replaceAll("[\\s\\p{Punct}（）()、，。：；%％/]", "");
        Set<String> out = new HashSet<>();
        for (int i = 0; i + 1 < t.length(); i++) {
            out.add(t.substring(i, i + 2));
        }
        return out;
    }
}
