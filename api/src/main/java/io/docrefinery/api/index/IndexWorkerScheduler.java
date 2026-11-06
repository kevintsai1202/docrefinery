package io.docrefinery.api.index;

import io.docrefinery.api.config.DocrefineryProperties;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 定時觸發建索引，與解析 worker 共用開關與輪詢間隔（{@code docrefinery.worker.*}）。
 * 只在有向量模型（VOYAGE_API_KEY）時由 AiConfig 建立；測試改手動呼叫 {@link IndexWorker#runOnce()}。
 */
public class IndexWorkerScheduler {

    private final IndexWorker worker;
    private final DocrefineryProperties props;

    public IndexWorkerScheduler(IndexWorker worker, DocrefineryProperties props) {
        this.worker = worker;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${docrefinery.worker.poll-interval:5s}")
    public void poll() {
        if (!props.worker().enabled()) {
            return;
        }
        while (worker.runOnce()) {
            // 持續處理直到沒有待建索引的文件
        }
    }
}
