package io.docrefinery.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 每輪處理上限：達上限就停（交還執行緒），沒有待處理項目也停。
 */
class WorkerLoopTest {

    @AfterEach
    void reset() {
        WorkerLoop.configure(() -> WorkerLoop.DEFAULT_MAX_PER_TICK);
    }

    @Test
    void stopsAtMaxPerTick() {
        WorkerLoop.configure(() -> 3);
        AtomicInteger calls = new AtomicInteger();

        int n = WorkerLoop.drain(() -> calls.incrementAndGet() > 0);

        assertThat(n).isEqualTo(3);
        assertThat(calls).hasValue(3);
    }

    @Test
    void stopsWhenQueueEmpty() {
        AtomicInteger left = new AtomicInteger(2);

        assertThat(WorkerLoop.drain(() -> left.getAndDecrement() > 0)).isEqualTo(2);
    }

    @Test
    void invalidMaxStillProcessesOne() {
        WorkerLoop.configure(() -> 0);

        assertThat(WorkerLoop.drain(() -> true)).isEqualTo(1);
    }
}
