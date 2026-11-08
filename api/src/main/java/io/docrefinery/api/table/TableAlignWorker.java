package io.docrefinery.api.table;

import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.core.profile.TableRules;
import io.docrefinery.llm.audit.CorrelationIds;
import io.docrefinery.pipeline.table.align.TableAligner;
import io.docrefinery.pipeline.table.align.TableCategorizer;
import io.docrefinery.storage.schema.CategoryRow;
import io.docrefinery.storage.schema.DimensionRow;
import io.docrefinery.storage.schema.ProjectSchemaStore;
import io.docrefinery.storage.table.AlignClaim;
import io.docrefinery.storage.table.AlignResult;
import io.docrefinery.storage.table.AlignTable;
import io.docrefinery.storage.table.CandidateRow;
import io.docrefinery.storage.table.TableFactStore;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 背景對齊（M3 階段 B）：已入庫的表格歸到專案的表格種類，事實的列／欄標籤對齊專案維度的標準值，
 * 依單位倍率換算，對不到的標籤累積成待確認清單。讀已入庫的事實，不重新解析或抽表格；
 * 專案定義或字典修改後重設對齊狀態即重跑。
 */
public class TableAlignWorker {

    private static final Logger log = LoggerFactory.getLogger(TableAlignWorker.class);
    private static final int MAX_ERROR_CHARS = 2000;
    /** 給 Jev 看的表頭與列標籤字數上限。 */
    private static final int SAMPLE_CHARS = 1500;

    private final TableFactStore store;
    private final ProjectSchemaStore schema;
    private final TableCategorizer categorizer;
    private final RuntimeSettings settings;
    private final Clock clock;
    private final Duration lease;

    public TableAlignWorker(TableFactStore store, ProjectSchemaStore schema, TableCategorizer categorizer,
                            RuntimeSettings settings, Clock clock, Duration lease) {
        this.store = store;
        this.schema = schema;
        this.categorizer = categorizer;
        this.settings = settings;
        this.clock = clock;
        this.lease = lease;
    }

    /**
     * 處理一份待對齊文件。
     *
     * @return 有領到文件（不論成敗）為 true
     */
    public boolean runOnce() {
        Optional<AlignClaim> claimed = store.claimAlign(clock.instant(), lease);
        if (claimed.isEmpty()) {
            return backfillSummary();
        }
        AlignClaim c = claimed.get();
        try {
            List<AlignTable> tables = store.alignInputs(c.documentId());
            List<CategoryRow> categories = schema.categories(c.projectId());
            List<DimensionRow> dimensions = schema.dimensions(c.projectId());
            TableRules rules = settings.tableRules(c.domain(), c.projectId());
            TableAligner aligner = new TableAligner(dimensions, rules);
            // 文件層 metadata：表格沒有期間或地區時繼承（表格層級判斷，不逐格補，避免把文件日期蓋到缺年份的列）
            java.util.Map<String, Object> meta = store.metadata(c.documentId()).orElse(java.util.Map.of());
            String docPeriod = (String) meta.get("period");
            String docRegion = (String) meta.get("region");

            List<TableCategorizer.Result> cats = categorizer.categorize(
                    tables.stream().map(TableAlignWorker::input).toList(), categories,
                    settings.getDouble("table.review-threshold", c.projectId()),
                    CorrelationIds.document(c.documentId()));

            List<AlignResult.Table> tableResults = new ArrayList<>();
            List<AlignResult.Fact> factResults = new ArrayList<>();
            for (int i = 0; i < tables.size(); i++) {
                AlignTable t = tables.get(i);
                TableCategorizer.Result cat = cats.get(i);
                Set<String> found = new HashSet<>();
                List<TableAligner.FactResult> results = new ArrayList<>();
                // 合併維度的列：同一分組內沒有維度值的列沿用上一個有維度值的列（依列順序）
                io.docrefinery.pipeline.table.align.RowDimensionCarry carry =
                        new io.docrefinery.pipeline.table.align.RowDimensionCarry();
                int currentRow = Integer.MIN_VALUE;
                java.util.Map<String, String> carried = java.util.Map.of();
                for (AlignTable.Fact f : t.facts()) {
                    TableAligner.FactResult r = aligner.align(new TableAligner.FactInput(f.id(), f.rowLabels(),
                            f.colLabels(), f.unit(), f.value()));
                    if (f.rowNo() != currentRow) {
                        currentRow = f.rowNo();
                        carried = carry.next(f.rowLabels(), aligner.rowDimensions(f.rowLabels()), r.total());
                    }
                    if (!carried.isEmpty()) {
                        java.util.Map<String, String> dims = new java.util.LinkedHashMap<>(r.dimensions());
                        List<String> codes = new ArrayList<>();
                        carried.forEach((k, v) -> {
                            if (dims.putIfAbsent(k, v) == null) {
                                codes.add(k);
                            }
                        });
                        if (!codes.isEmpty()) {
                            dims.put("carried", String.join(",", codes));
                        }
                        r = new TableAligner.FactResult(r.id(), dims, r.total(), r.stdValue(), r.stdUnit(),
                                r.indicator());
                    }
                    found.addAll(r.dimensions().keySet());
                    results.add(r);
                }
                boolean inheritRegion = docRegion != null && !found.contains("region");
                boolean inheritPeriod = docPeriod != null && t.facts().stream().allMatch(f -> f.period() == null);
                for (TableAligner.FactResult r : results) {
                    java.util.Map<String, String> dims = new java.util.LinkedHashMap<>(r.dimensions());
                    List<String> inherited = new ArrayList<>();
                    if (inheritRegion) {
                        dims.put("region", docRegion);
                        inherited.add("region");
                    }
                    if (inheritPeriod) {
                        inherited.add("period");
                    }
                    if (!inherited.isEmpty()) {
                        dims.put("inherited", String.join(",", inherited));
                    }
                    factResults.add(new AlignResult.Fact(r.id(), dims, r.total(), r.stdValue(), r.stdUnit(),
                            r.indicator(), inheritPeriod ? docPeriod : null));
                }
                if (inheritRegion) {
                    found.add("region");
                }
                tableResults.add(new AlignResult.Table(t.tableId(), cat.code(), cat.source(), cat.confidence(),
                        issues(cat, categories, dimensions, found)));
            }
            if (!store.applyAlignment(c.documentId(), new AlignResult(tableResults, factResults))) {
                log.info("對齊結果過期捨棄 document={}", c.documentId());
                return true;
            }
            List<CandidateRow> candidates = aligner.unmatched().stream()
                    .map(u -> new CandidateRow(u.key(), u.rawSamples(), u.groupLabel(), u.occurrences(), null, null,
                            "PENDING"))
                    .toList();
            store.upsertCandidates(c.projectId(), candidates, clock.instant());
            summarize(c.documentId());
            log.info("對齊完成 document={} tables={} facts={} unmatched={}", c.documentId(), tables.size(),
                    factResults.size(), candidates.size());
        } catch (RuntimeException e) {
            String error = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.warn("對齊失敗 document={}: {}", c.documentId(), error);
            store.markAlignFailed(c.documentId(),
                    error.length() <= MAX_ERROR_CHARS ? error : error.substring(0, MAX_ERROR_CHARS));
        }
        return true;
    }

    /** 種類判斷輸入：表名與前幾格的列欄標籤。 */
    private static TableCategorizer.Input input(AlignTable t) {
        Set<String> labels = new java.util.LinkedHashSet<>();
        for (AlignTable.Fact f : t.facts()) {
            labels.addAll(f.colLabels());
            labels.addAll(f.rowLabels());
            if (labels.size() > 60) {
                break;
            }
        }
        String sample = String.join("、", labels);
        return new TableCategorizer.Input(t.title(),
                sample.length() <= SAMPLE_CHARS ? sample : sample.substring(0, SAMPLE_CHARS));
    }

    /** 待審原因：種類不確定、缺少種類預期的維度或必填維度。 */
    private static List<String> issues(TableCategorizer.Result cat, List<CategoryRow> categories,
                                       List<DimensionRow> dimensions, Set<String> found) {
        List<String> out = new ArrayList<>();
        if (cat.review()) {
            out.add(cat.code() == null ? "表格種類判斷不了" : "表格種類信心低（" + "%.2f".formatted(cat.confidence()) + "）");
        }
        Map<String, String> names = dimensions.stream()
                .collect(Collectors.toMap(DimensionRow::code, DimensionRow::name));
        Set<String> expected = new java.util.LinkedHashSet<>();
        categories.stream().filter(x -> x.code().equals(cat.code())).findFirst()
                .ifPresent(x -> expected.addAll(x.expectedDimensions()));
        dimensions.stream().filter(DimensionRow::required).forEach(d -> expected.add(d.code()));
        List<String> missing = expected.stream().filter(code -> !found.contains(code))
                .map(code -> names.getOrDefault(code, code)).toList();
        if (!missing.isEmpty()) {
            out.add("缺少預期維度：" + String.join("、", missing));
        }
        return out;
    }

    /**
     * 產生文件所有表格的摘要 JSON（程式計算，不經 LLM；需要對齊寫入的 is_total）。失敗只記 log，不影響對齊結果。
     */
    void summarize(UUID documentId) {
        for (io.docrefinery.storage.table.TableFactStore.SummaryTable t : store.summaryTables(documentId)) {
            saveSummary(t);
        }
    }

    /** 表格摘要 highlights（LLM＋Jev；回傳 null＝不產生）。 */
    private java.util.function.Supplier<io.docrefinery.pipeline.table.summary.TableHighlighter> highlighter = () -> null;

    /** 設定 highlights 產生器。 */
    public TableAlignWorker withHighlighter(
            java.util.function.Supplier<io.docrefinery.pipeline.table.summary.TableHighlighter> highlighter) {
        this.highlighter = highlighter;
        return this;
    }

    /** 沒有待對齊的文件時，補一張沒有摘要（或版本較舊）的表；都有了再補一張 highlights。 */
    private boolean backfillSummary() {
        int version = io.docrefinery.pipeline.table.summary.TableSummaryBuilder.VERSION;
        if (store.tableNeedingSummary(version).map(t -> {
            saveSummary(t);
            return true;
        }).orElse(false)) {
            return true;
        }
        io.docrefinery.pipeline.table.summary.TableHighlighter h = highlighter.get();
        if (h == null) {
            return false;
        }
        Optional<UUID> table = store.tableNeedingHighlights(version);
        if (table.isEmpty()) {
            return false;
        }
        try {
            Map<String, Object> summary = SUMMARY_JSON.readValue(store.summary(table.get()).orElseThrow(),
                    new tools.jackson.core.type.TypeReference<Map<String, Object>>() { });
            store.saveSummary(table.get(), SUMMARY_JSON.writeValueAsString(h.highlight(summary)));
        } catch (RuntimeException e) {
            // 失敗記空 highlights，避免無限重試；改版（version）時會重算
            log.warn("表格重點失敗 table={}: {}", table.get(), e.toString());
            store.markHighlightsFailed(table.get(), e.getClass().getSimpleName());
        }
        return true;
    }

    private void saveSummary(io.docrefinery.storage.table.TableFactStore.SummaryTable t) {
        try {
            store.saveSummary(t.id(), SUMMARY_JSON.writeValueAsString(
                    io.docrefinery.pipeline.table.summary.TableSummaryBuilder.build(t, store.summaryFacts(t.id()))));
        } catch (RuntimeException e) {
            // 失敗的表寫入帶 error 的摘要（版本為目前版本），避免補產生時無限重試同一張
            log.warn("表格摘要失敗 table={}: {}", t.id(), e.toString());
            store.saveSummary(t.id(), "{\"version\": " + io.docrefinery.pipeline.table.summary.TableSummaryBuilder.VERSION
                    + ", \"error\": \"" + e.getClass().getSimpleName() + "\"}");
        }
    }

    private static final tools.jackson.databind.json.JsonMapper SUMMARY_JSON =
            tools.jackson.databind.json.JsonMapper.builder().build();
}
