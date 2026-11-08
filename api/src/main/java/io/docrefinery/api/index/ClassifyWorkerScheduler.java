package io.docrefinery.api.index;

import io.docrefinery.api.config.DocrefineryProperties;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 定時觸發議題歸類，與解析 worker 共用開關與輪詢間隔。只在有 Jev 與向量模型時由 AiConfig 建立。
 */
public class ClassifyWorkerScheduler {

    private final ClassifyWorker worker;
    /** 背景處理開關（每次輪詢讀取，可在設定頁即時暫停）。 */
    private final java.util.function.BooleanSupplier enabled;

    public ClassifyWorkerScheduler(ClassifyWorker worker, DocrefineryProperties props) {
        this(worker, () -> props.worker().enabled());
    }

    public ClassifyWorkerScheduler(ClassifyWorker worker, java.util.function.BooleanSupplier enabled) {
        this.worker = worker;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${docrefinery.worker.poll-interval:5s}")
    public void poll() {
        if (!enabled.getAsBoolean()) {
            return;
        }
        // 每輪最多處理 worker.max-per-tick 筆，其餘下一輪再接（不獨佔排程執行緒）
        io.docrefinery.api.config.WorkerLoop.drain("classify", worker::runOnce);
    }
}
