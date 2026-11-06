package io.docrefinery.api.task;

import io.docrefinery.api.config.DocrefineryProperties;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定時觸發 worker。每次觸發把排隊中的任務處理完才結束；沒有任務時等 poll-interval 再試。
 * 設定 {@code docrefinery.worker.enabled=false} 可停用（測試改手動呼叫 {@link ParseWorker#runOnce()}）。
 */
@Component
public class ParseWorkerScheduler {

    private final ParseWorker worker;
    private final DocrefineryProperties props;

    public ParseWorkerScheduler(ParseWorker worker, DocrefineryProperties props) {
        this.worker = worker;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${docrefinery.worker.poll-interval:5s}")
    public void poll() {
        if (!props.worker().enabled()) {
            return;
        }
        while (worker.runOnce()) {
            // 持續處理直到沒有可認領的任務
        }
    }
}
