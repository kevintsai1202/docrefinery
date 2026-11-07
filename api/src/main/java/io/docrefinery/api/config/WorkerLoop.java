package io.docrefinery.api.config;

import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

/**
 * 背景工作每輪的處理迴圈：連續處理到沒有待處理項目，或達到每輪上限就交還執行緒（下一輪輪詢再繼續）。
 * 搭配排程執行緒池（spring.task.scheduling.pool.size），慢的工作（解析、摘要）不會讓其他階段一直等。
 * 上限取自設定頁的 worker.max-per-tick（啟動時由 {@link #configure} 接上，未接上時用預設值）。
 */
public final class WorkerLoop {

    /** 未接上設定時的每輪上限。 */
    static final int DEFAULT_MAX_PER_TICK = 10;

    /** 每輪上限的來源（每輪讀取，設定頁修改立即生效）。 */
    private static volatile IntSupplier maxPerTick = () -> DEFAULT_MAX_PER_TICK;

    private WorkerLoop() {
    }

    /** 接上設定頁的每輪上限。 */
    public static void configure(IntSupplier max) {
        maxPerTick = max;
    }

    /**
     * 執行一輪。
     *
     * @param runOnce 處理一筆，有處理到回傳 true
     * @return 本輪處理筆數
     */
    public static int drain(BooleanSupplier runOnce) {
        int max = Math.max(1, maxPerTick.getAsInt());
        int n = 0;
        while (n < max && runOnce.getAsBoolean()) {
            n++;
        }
        return n;
    }
}
