package io.docrefinery.api.batch;

import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.storage.batch.BatchJobStore;
import io.docrefinery.storage.batch.BatchJobStore.BatchRow;
import io.docrefinery.storage.batch.BatchJobStore.Cost;
import io.docrefinery.storage.batch.BatchJobStore.Item;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * 批次任務：建立（重新摘要、重新對齊）與進度檢視。進度由各文件該階段的狀態推導，worker 不必回報。
 */
@Service
public class BatchService {

    /**
     * 批次進度。
     *
     * @param done             已完成
     * @param failed           失敗
     * @param running          處理中
     * @param waiting          等待中
     * @param etaSeconds       預估剩餘秒數（尚無完成時為 null）
     * @param secondsPerDoc    平均每份耗時（批次開始到現在 ÷ 已結束份數；含同時處理的效果）
     * @param concurrency      此階段的同時處理文件數設定
     */
    public record BatchView(BatchRow batch, int total, int done, int failed, int running, int waiting,
                            Long etaSeconds, Double secondsPerDoc, int concurrency, List<Cost> cost, List<Item> items) {
    }

    /** 建立結果。 */
    public record Created(UUID batchId, int documents, int skipped, String note) {
    }

    private final BatchJobStore store;
    private final RuntimeSettings settings;
    private final Clock clock;

    public BatchService(BatchJobStore store, RuntimeSettings settings, Clock clock) {
        this.store = store;
        this.settings = settings;
        this.clock = clock;
    }

    /**
     * 重新摘要（章節與文件摘要）。
     *
     * @param documents       指定文件；null 時依 onlyNeedsReview 決定
     * @param onlyNeedsReview 只重做含待審摘要的文件；否則全部已建索引的文件
     */
    public Created redigest(UUID projectId, List<UUID> documents, boolean onlyNeedsReview, String actor) {
        List<UUID> targets = documents != null && !documents.isEmpty() ? documents
                : onlyNeedsReview ? store.documentsWithDigestReview(projectId) : store.indexedDocuments(projectId);
        BatchJobStore.Reset r = store.resetDigest(targets);
        String label = onlyNeedsReview && (documents == null || documents.isEmpty()) ? "重新摘要（含待審的文件）" : "重新摘要";
        UUID id = r.reset().isEmpty() ? null : store.create(projectId, BatchJobStore.REDIGEST, "digest", label,
                r.reset(), r.skipped().size(), actor, clock.instant());
        String note = settings.getBool("ai.result-cache", null)
                ? "結果快取開啟中：內容與提示詞都沒變的章節會直接沿用先前結果（不重新呼叫 LLM）；要強制重生請先在設定頁關閉「結果快取」。"
                : null;
        return new Created(id, r.reset().size(), r.skipped().size(), note);
    }

    /** 記錄重新對齊（定義或字典修改後由系統觸發）；沒有文件時不建立。 */
    public Optional<UUID> recordRealign(UUID projectId, List<UUID> documents, String label, String actor) {
        if (documents.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(store.create(projectId, BatchJobStore.REALIGN, "align", label, documents, 0, actor,
                clock.instant()));
    }

    public List<BatchView> list(UUID projectId, int limit) {
        return store.list(projectId, limit).stream().map(this::view).toList();
    }

    public Optional<BatchView> get(UUID batchId) {
        return store.get(batchId).map(this::view);
    }

    /** 推導進度；全部結束時寫入結束時間（只寫一次）。 */
    BatchView view(BatchRow b) {
        List<Item> items = store.items(b);
        int done = count(items, "DONE");
        int failed = count(items, "FAILED");
        int running = count(items, "RUNNING");
        int waiting = items.size() - done - failed - running;
        Instant now = clock.instant();
        Instant end = b.finishedAt();
        if (end == null && running == 0 && waiting == 0 && !items.isEmpty()) {
            store.markFinished(b.id(), now);
            end = now;
        }
        int finished = done + failed;
        Double perDoc = null;
        Long eta = null;
        if (finished > 0) {
            double elapsed = Duration.between(b.createdAt(), end == null ? now : end).toMillis() / 1000.0;
            perDoc = elapsed / finished;
            eta = end != null ? 0L : Math.round(perDoc * (running + waiting));
        }
        BatchRow row = end == b.finishedAt() ? b : new BatchRow(b.id(), b.projectId(), b.kind(), b.stage(), b.label(),
                b.documentIds(), b.skipped(), b.createdBy(), b.createdAt(), end);
        return new BatchView(row, items.size(), done, failed, running, waiting, eta, perDoc,
                settings.getInt("worker.concurrency." + b.stage(), null), store.cost(b), items);
    }

    private static int count(List<Item> items, String status) {
        return (int) items.stream().filter(i -> status.equals(i.status())).count();
    }
}
