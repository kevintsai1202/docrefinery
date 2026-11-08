package io.docrefinery.api.task;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定時觸發 worker。每次觸發把排隊中的任務處理完才結束；沒有任務時等 poll-interval 再試。
 * 設定 {@code docrefinery.worker.enabled=false} 可停用（測試改手動呼叫 {@link ParseWorker#runOnce()}）。
 */
@Component
public class ParseWorkerScheduler {

    private final ParseWorker worker;
    /** 執行期設定（背景處理開關可在設定頁即時暫停）。 */
    private final io.docrefinery.api.settings.RuntimeSettings settings;
    private final io.docrefinery.api.config.DocrefineryProperties props;

    public ParseWorkerScheduler(ParseWorker worker, io.docrefinery.api.settings.RuntimeSettings settings,
            io.docrefinery.api.config.DocrefineryProperties props) {
        this.worker = worker;
        this.settings = settings;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${docrefinery.worker.poll-interval:5s}")
    public void poll() {
        // 設定檔的 worker.enabled 是總開關（false 時完全不查資料庫，測試用）；開啟時再看設定頁的開關
        if (!props.worker().enabled() || !settings.workerEnabled()) {
            return;
        }
        // 每輪最多處理 worker.max-per-tick 筆，其餘下一輪再接（不獨佔排程執行緒）
        io.docrefinery.api.config.WorkerLoop.drain("parse", worker::runOnce);
    }
}
