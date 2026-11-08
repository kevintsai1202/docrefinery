package io.docrefinery.api.audit;

import java.util.function.BooleanSupplier;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 定時檢查各專案的稽核資料指紋（已對齊的表格與事實），有變動就重跑稽核（每輪最多一個專案；與其他背景工作共用開關）。
 */
public class AuditScheduler {

    private final AuditService audit;
    /** 背景處理開關。 */
    private final BooleanSupplier enabled;

    public AuditScheduler(AuditService audit, BooleanSupplier enabled) {
        this.audit = audit;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${docrefinery.worker.poll-interval:5s}")
    public void poll() {
        if (enabled.getAsBoolean()) {
            audit.runStale();
        }
    }
}
