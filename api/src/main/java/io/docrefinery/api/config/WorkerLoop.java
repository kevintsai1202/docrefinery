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

    /** 各階段的同時處理文件數（階段代碼 → 數量；未接上時為 1）。 */
    private static volatile java.util.function.ToIntFunction<String> concurrency = stage -> 1;

    /** 接上設定頁的每輪上限。 */
    public static void configure(IntSupplier max) {
        maxPerTick = max;
    }

    /** 接上設定頁的同時處理文件數（worker.concurrency.&lt;階段&gt;）。 */
    public static void configureConcurrency(java.util.function.ToIntFunction<String> perStage) {
        concurrency = perStage;
    }

    /**
     * 執行一輪，同時處理多份文件：開 N 條虛擬執行緒各自領取處理，合計不超過每輪上限。
     * 領取用 FOR UPDATE SKIP LOCKED，多條執行緒不會領到同一份。
     *
     * @param stage 階段代碼（parse、index、digest、classify、summary、table、align）
     * @return 本輪處理筆數
     */
    public static int drain(String stage, BooleanSupplier runOnce) {
        int n = Math.max(1, concurrency.applyAsInt(stage));
        if (n == 1) {
            return drain(runOnce);
        }
        int max = Math.max(1, maxPerTick.getAsInt());
        java.util.concurrent.atomic.AtomicInteger started = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger processed = new java.util.concurrent.atomic.AtomicInteger();
        try (java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < n; i++) {
                pool.submit(() -> {
                    // 先佔名額再處理：沒領到（回 false）就結束這條執行緒
                    while (started.getAndIncrement() < max && runOnce.getAsBoolean()) {
                        processed.incrementAndGet();
                    }
                });
            }
        }
        return processed.get();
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
