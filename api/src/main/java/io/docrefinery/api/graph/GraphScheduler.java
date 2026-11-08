package io.docrefinery.api.graph;

import java.util.function.BooleanSupplier;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 定時檢查各專案資料指紋，有變動就重建圖（每輪最多重建一個專案；與其他背景工作共用開關與輪詢間隔）。
 */
public class GraphScheduler {

    private final GraphService graph;
    /** 背景處理開關。 */
    private final BooleanSupplier enabled;

    public GraphScheduler(GraphService graph, BooleanSupplier enabled) {
        this.graph = graph;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${docrefinery.worker.poll-interval:5s}")
    public void poll() {
        if (enabled.getAsBoolean()) {
            graph.rebuildStale();
        }
    }
}
