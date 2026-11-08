package io.docrefinery.api.audit;

import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.llm.jev.JevAnswer;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.llm.jev.JevQuestion;
import io.docrefinery.pipeline.table.audit.SumCheck;
import io.docrefinery.storage.audit.AuditStore;
import io.docrefinery.storage.table.TableFactStore;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * 稽核服務（第一項：表內加總一致性）。
 * <ol>
 *   <li>程式檢查（{@link SumCheck}）：已對齊文件的每張表，找出合計≠細項加總的格。</li>
 *   <li>Jev 判斷原因：四捨五入、原表如此、本來就不是加總 → 自動排除；解析錯誤或信心不足 → 留待人工覆核。</li>
 *   <li>資料指紋變動時由排程自動重跑，頁面也可手動重跑。</li>
 * </ol>
 */
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);
    /** 原因判斷的問題（改內容時記得讓舊判斷失效：detail 不變就不重判）。 */
    static final JevQuestion CAUSE = new JevQuestion.Choice("""
            `finding` 是一張統計表中「合計」格與其細項加總不相符的情形：`total` 是合計格的數值，`parts` 是程式認定的細項，\
            `sum` 是細項加總，`diff` 是差距，`table` 是表格標題。最可能的原因是哪一個？""", Map.of(
            "ROUNDING", "細項與合計各自四捨五入（例如以千人、萬元、百分比的小數呈現），差距相對於合計很小",
            "SOURCE_AS_IS", "原表本來就加不起來：例如複選題、有未列出的「其他」或「不詳」項、合計含未細分部分",
            "NOT_A_SUM", "這些細項本來就不該相加：例如平均數、比率、不同單位、時間點或重疊分類，程式誤把它們當成細項",
            "PARSE_ERROR", "數字被解析錯：例如少一位或多一位數、小數點錯位、千分位被拆開、欄列錯位、OCR 把數字認錯"));

    private final AuditStore store;
    private final TableFactStore tables;
    /** 可為 null（未設定 Jev 金鑰時只做程式檢查，全部留待人工覆核）。 */
    private final JevClient jev;
    private final RuntimeSettings settings;
    private final JsonMapper json = JsonMapper.builder().build();
    private final Clock clock;

    public AuditService(AuditStore store, TableFactStore tables, JevClient jev, RuntimeSettings settings,
                        Clock clock) {
        this.store = store;
        this.tables = tables;
        this.jev = jev;
        this.settings = settings;
        this.clock = clock;
    }

    /** 排程每輪呼叫：重跑一個資料有變動的專案；有重跑回 true。 */
    public boolean runStale() {
        for (UUID p : store.projects()) {
            String fp = store.fingerprint(p);
            if (!store.ranFingerprint(p).map(fp::equals).orElse(false)) {
                run(p);
                return true;
            }
        }
        return false;
    }

    /** 執行結果。 */
    public record Result(int tables, int findings, int judged) {
    }

    /** 立即稽核一個專案：程式檢查全部表格，再判斷尚未判斷的發現原因。 */
    public Result run(UUID projectId) {
        String fp = store.fingerprint(projectId);
        List<AuditStore.TableRef> refs = store.tables(projectId);
        List<AuditStore.NewFinding> found = new ArrayList<>();
        for (AuditStore.TableRef t : refs) {
            List<SumCheck.Cell> cells = tables.summaryFacts(t.id()).stream().filter(TableFactStore.SummaryFact::valid)
                    .map(f -> new SumCheck.Cell(f.rowNo(), f.colNo(), f.rowLabels(), f.colLabels(), f.value(), f.unit()))
                    .toList();
            List<SumCheck.Finding> fs = SumCheck.check(cells);
            for (SumCheck.Finding f : fs) {
                found.add(new AuditStore.NewFinding(t.id(), t.documentId(), t.blockId(), t.pageNo(),
                        AuditStore.SUM_MISMATCH, f.axis().name(), f.row(), f.col(),
                        detail(f, incomplete(t.title(), fs, f))));
            }
        }
        int n = store.replace(projectId, found, fp, refs.size(), clock.instant());
        int judged = judge(projectId);
        log.info("稽核 project={} tables={} findings={} judged={}", projectId, refs.size(), n, judged);
        return new Result(refs.size(), n, judged);
    }

    /**
     * 細項不全（需跨頁合併或補擷取）：細項加起來比合計少 5% 以上，且表名有「續」，或同一張表有 {@value #INCOMPLETE_MIN}
     * 筆以上不符、全部都是加不滿（系統性缺欄或缺列，多半是表格接到下一頁還沒合併）。
     */
    static boolean incomplete(String title, List<SumCheck.Finding> all, SumCheck.Finding f) {
        if (!materiallyShort(f)) {
            return false;
        }
        if (title != null && title.contains("續")) {
            return true;
        }
        return all.size() >= INCOMPLETE_MIN && all.stream().allMatch(AuditService::materiallyShort);
    }

    /** 加不滿且差距超過合計的 5%（小差距交給四捨五入判斷）。 */
    private static boolean materiallyShort(SumCheck.Finding f) {
        return f.diff().signum() > 0 && f.total().signum() > 0
                && f.diff().compareTo(f.total().multiply(new java.math.BigDecimal("0.05"))) > 0;
    }

    /** 判定「系統性加不滿」的最少不符筆數。 */
    static final int INCOMPLETE_MIN = 3;
    /** 細項不全的原因代碼（不送 Jev，留待人工覆核：提醒需要跨頁合併）。 */
    static final String INCOMPLETE = "INCOMPLETE";

    /** 發現的明細 JSON（頁面顯示、Jev state 共用）。 */
    private String detail(SumCheck.Finding f, boolean incomplete) {
        Map<String, Object> d = new LinkedHashMap<>();
        if (incomplete) {
            d.put("incomplete", true);
        }
        d.put("totalLabel", f.totalLabel());
        d.put("total", f.total());
        d.put("sum", f.sum());
        d.put("diff", f.diff());
        d.put("parts", f.parts().stream().map(p -> Map.of("label", p.label(), "row", p.row(), "col", p.col(),
                "value", p.value())).toList());
        return json.writeValueAsString(d);
    }

    /** 判斷尚未判斷的發現原因：細項不全的直接標記（不送 Jev）；沒有 Jev 時其餘不判（留 OPEN）。 */
    private int judge(UUID projectId) {
        double min = settings.getDouble("audit.cause-min-confidence", projectId);
        int n = 0;
        for (AuditStore.Finding f : store.unjudged(projectId, 500)) {
            if (f.detail().contains("\"incomplete\": true") || f.detail().contains("\"incomplete\":true")) {
                store.judge(f.id(), INCOMPLETE, 1.0, "OPEN");
                n++;
                continue;
            }
            if (jev == null) {
                continue;
            }
            try {
                Map<String, Object> state = Map.of("table", f.title() == null ? "" : f.title(),
                        "finding", json.readValue(f.detail(), Map.class));
                JevAnswer a = jev.ask("audit-sum-cause", state, Map.of("cause", CAUSE), null).get("cause");
                if (a instanceof JevAnswer.Choice c) {
                    store.judge(f.id(), c.choice(), c.confidence(), status(c.choice(), c.confidence(), min));
                    n++;
                }
            } catch (RuntimeException e) {
                log.warn("稽核原因判斷失敗 finding={}: {}", f.id(), e.getMessage());
            }
        }
        return n;
    }

    /** 判為非錯誤且信心足夠 → AUTO_CLEARED；其餘（解析錯誤、信心不足）→ OPEN 待人工覆核。 */
    static String status(String cause, double confidence, double min) {
        return !"PARSE_ERROR".equals(cause) && confidence >= min ? "AUTO_CLEARED" : "OPEN";
    }
}
