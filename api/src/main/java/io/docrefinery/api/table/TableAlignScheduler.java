package io.docrefinery.api.table;

import java.util.function.BooleanSupplier;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 定時觸發對齊，與其他背景處理共用開關與輪詢間隔。
 */
public class TableAlignScheduler {

    private final TableAlignWorker worker;
    /** 背景處理開關（每次輪詢讀取）。 */
    private final BooleanSupplier enabled;

    public TableAlignScheduler(TableAlignWorker worker, BooleanSupplier enabled) {
        this.worker = worker;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${docrefinery.worker.poll-interval:5s}")
    public void poll() {
        if (!enabled.getAsBoolean()) {
            return;
        }
        // 每輪最多處理 worker.max-per-tick 筆，其餘下一輪再接（不獨佔排程執行緒）
        io.docrefinery.api.config.WorkerLoop.drain("align", worker::runOnce);
    }
}
