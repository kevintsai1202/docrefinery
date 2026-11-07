package io.docrefinery.api.table;

import java.util.function.BooleanSupplier;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 定時觸發表格入庫，與解析 worker 共用開關與輪詢間隔。
 */
public class TableWorkerScheduler {

    private final TableWorker worker;
    /** 背景處理開關（每次輪詢讀取，可在設定頁即時暫停）。 */
    private final BooleanSupplier enabled;

    public TableWorkerScheduler(TableWorker worker, BooleanSupplier enabled) {
        this.worker = worker;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${docrefinery.worker.poll-interval:5s}")
    public void poll() {
        if (!enabled.getAsBoolean()) {
            return;
        }
        while (worker.runOnce()) {
            // 持續處理直到沒有待入庫的文件
        }
    }
}
