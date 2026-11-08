package io.docrefinery.api.index;

import io.docrefinery.api.config.DocrefineryProperties;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 定時觸發建索引，與解析 worker 共用開關與輪詢間隔（{@code docrefinery.worker.*}）。
 * 只在有向量模型（VOYAGE_API_KEY）時由 AiConfig 建立；測試改手動呼叫 {@link IndexWorker#runOnce()}。
 */
public class IndexWorkerScheduler {

    private final IndexWorker worker;
    /** 背景處理開關（每次輪詢讀取，可在設定頁即時暫停）。 */
    private final java.util.function.BooleanSupplier enabled;

    public IndexWorkerScheduler(IndexWorker worker, DocrefineryProperties props) {
        this(worker, () -> props.worker().enabled());
    }

    public IndexWorkerScheduler(IndexWorker worker, java.util.function.BooleanSupplier enabled) {
        this.worker = worker;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${docrefinery.worker.poll-interval:5s}")
    public void poll() {
        if (!enabled.getAsBoolean()) {
            return;
        }
        // 每輪最多處理 worker.max-per-tick 筆，其餘下一輪再接（不獨佔排程執行緒）
        io.docrefinery.api.config.WorkerLoop.drain("index", worker::runOnce);
    }
}
