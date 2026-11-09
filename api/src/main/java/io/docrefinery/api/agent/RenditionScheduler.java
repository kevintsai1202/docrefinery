package io.docrefinery.api.agent;

import java.util.function.BooleanSupplier;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 定時產生排隊中的產出（加產一份）：每輪先把中斷的放回排隊，再最多產 {@value #PER_TICK} 份（每份一次 LLM 呼叫）。
 * 與其他背景工作共用開關。
 */
public class RenditionScheduler {

    /** 每輪最多幾份（一份約 20～60 秒）。 */
    static final int PER_TICK = 2;

    private final RenditionService renditions;
    private final BooleanSupplier enabled;

    public RenditionScheduler(RenditionService renditions, BooleanSupplier enabled) {
        this.renditions = renditions;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${docrefinery.worker.poll-interval:5s}")
    public void poll() {
        if (!enabled.getAsBoolean()) {
            return;
        }
        renditions.resetStale();
        for (int i = 0; i < PER_TICK && renditions.processNext(); i++) {
            // 逐一產生
        }
    }
}
