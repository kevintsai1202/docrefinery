package io.docrefinery.api.index;

import io.docrefinery.api.config.DocrefineryProperties;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 定時觸發報告×議題摘要，與解析 worker 共用開關與輪詢間隔。只在 LLM、Jev、向量模型都有時由 AiConfig 建立。
 */
public class SummarizeWorkerScheduler {

    private final SummarizeWorker worker;
    private final DocrefineryProperties props;

    public SummarizeWorkerScheduler(SummarizeWorker worker, DocrefineryProperties props) {
        this.worker = worker;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${docrefinery.worker.poll-interval:5s}")
    public void poll() {
        if (!props.worker().enabled()) {
            return;
        }
        while (worker.runOnce()) {
            // 持續處理直到沒有待摘要的文件
        }
    }
}
