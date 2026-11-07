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
        while (worker.runOnce()) {
            // 持續處理直到沒有待對齊的文件
        }
    }
}
