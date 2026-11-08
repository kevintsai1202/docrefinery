package io.docrefinery.api.index;

import org.springframework.scheduling.annotation.Scheduled;

/**
 * 定時觸發章節與文件摘要，與解析 worker 共用開關與輪詢間隔。只在 LLM 與向量模型都有時由 AiConfig 建立。
 */
public class DigestWorkerScheduler {

    private final DigestWorker worker;
    /** 背景處理開關（每次輪詢讀取，可在設定頁即時暫停）。 */
    private final java.util.function.BooleanSupplier enabled;

    public DigestWorkerScheduler(DigestWorker worker, java.util.function.BooleanSupplier enabled) {
        this.worker = worker;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${docrefinery.worker.poll-interval:5s}")
    public void poll() {
        if (!enabled.getAsBoolean()) {
            return;
        }
        io.docrefinery.api.config.WorkerLoop.drain("digest", worker::runOnce);
    }
}
