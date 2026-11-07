package io.docrefinery.api.index;

import io.docrefinery.pipeline.summary.TopicSummarizer;
import io.docrefinery.pipeline.summary.TopicSummaryResult;
import io.docrefinery.storage.summary.SummaryInput;
import io.docrefinery.storage.summary.TopicSummaryRow;
import io.docrefinery.storage.summary.TopicSummaryStore;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * 背景報告×議題摘要：歸類完成的文件，每個議題（不含「其他」）以 LLM 摘要、Jev 檢查重點是否有來源支持。
 * 輸入指紋沒變的議題沿用既有摘要（人工改判只重做受影響的議題）；待審切塊預設不納入。
 * 流程：交易內領取 → 交易外呼叫 LLM／Jev → 交易內寫入（途中被重設則捨棄）。
 */
public class SummarizeWorker {

    private static final Logger log = LoggerFactory.getLogger(SummarizeWorker.class);
    private static final int MAX_ERROR_CHARS = 2000;

    private final TopicSummaryStore store;
    private final TopicSummarizer summarizer;
    private final Clock clock;
    private final Duration lease;
    /** 待審切塊是否納入摘要（預設否：未確認的歸類不往下游送）。 */
    private final boolean includePendingReview;
    /** 寫進摘要紀錄的模型名稱。 */
    private final String model;
    private final JsonMapper json = JsonMapper.builder().build();
    /** 執行期設定（依專案取摘要選項、待審門檻）；null 用建立時的固定值。 */
    private final io.docrefinery.api.settings.RuntimeSettings settings;

    public SummarizeWorker(TopicSummaryStore store, TopicSummarizer summarizer, Clock clock, Duration lease,
            boolean includePendingReview, String model) {
        this(store, summarizer, clock, lease, includePendingReview, model, null);
    }

    public SummarizeWorker(TopicSummaryStore store, TopicSummarizer summarizer, Clock clock, Duration lease,
            boolean includePendingReview, String model, io.docrefinery.api.settings.RuntimeSettings settings) {
        this.settings = settings;
        this.store = store;
        this.summarizer = summarizer;
        this.clock = clock;
        this.lease = lease;
        this.includePendingReview = includePendingReview;
        this.model = model;
    }

    /**
     * 處理一份待摘要文件。
     *
     * @return 有領到文件（不論成敗）為 true
     */
    public boolean runOnce() {
        Optional<UUID> claimed = store.claimPending(clock.instant(), lease);
        if (claimed.isEmpty()) {
            return false;
        }
        UUID doc = claimed.get();
        try {
            UUID project = settings == null ? null : store.projectOf(doc).orElse(null);
            boolean includePending = settings == null ? includePendingReview
                    : settings.getBool("summary.include-pending-review", project);
            List<SummaryInput> inputs = settings == null ? store.inputs(doc)
                    : store.inputs(doc, settings.reviewThreshold(project));
            Map<String, List<SummaryInput>> included = new LinkedHashMap<>();
            Map<String, Integer> excluded = new LinkedHashMap<>();
            for (SummaryInput in : inputs) {
                if (in.needsReview() && !includePending) {
                    excluded.merge(in.topic(), 1, Integer::sum);
                } else {
                    included.computeIfAbsent(in.topic(), k -> new ArrayList<>()).add(in);
                }
            }
            Map<String, String> existing = store.fingerprints(doc);
            List<TopicSummaryRow> upserts = new ArrayList<>();
            for (Map.Entry<String, List<SummaryInput>> e : included.entrySet()) {
                List<UUID> ids = e.getValue().stream().map(SummaryInput::chunkId).toList();
                String fingerprint = TopicSummarizer.fingerprint(ids);
                if (fingerprint.equals(existing.get(e.getKey()))) {
                    continue;
                }
                TopicSummaryResult r = settings == null ? summarizer.summarize(doc, e.getKey(), e.getValue())
                        : summarizer.summarize(doc, e.getKey(), e.getValue(), settings.summaryOptions(project));
                upserts.add(new TopicSummaryRow(e.getKey(), json.writeValueAsString(r.points()), ids, fingerprint,
                        excluded.getOrDefault(e.getKey(), 0), model));
            }
            if (!store.apply(doc, upserts, included.keySet(), clock.instant())) {
                log.info("摘要結果過期捨棄 document={}", doc);
                return true;
            }
            log.info("摘要完成 document={} topics={} regenerated={}", doc, included.size(), upserts.size());
        } catch (RuntimeException e) {
            String error = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.warn("摘要失敗 document={}: {}", doc, error);
            store.markFailed(doc, error.length() <= MAX_ERROR_CHARS ? error : error.substring(0, MAX_ERROR_CHARS));
        }
        return true;
    }
}
