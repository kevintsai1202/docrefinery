package io.docrefinery.api.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * 分批頁範圍規劃。
 */
class BatchPlanTest {

    @Test
    void splitsIntoBatchesWithShortLastBatch() {
        assertThat(BatchPlan.remaining(12, 5, 0)).containsExactly(
                new PageRange(1, 5), new PageRange(6, 10), new PageRange(11, 12));
    }

    /** 重試時從已完成頁之後續跑。 */
    @Test
    void resumesAfterPagesDone() {
        assertThat(BatchPlan.remaining(12, 5, 5)).containsExactly(new PageRange(6, 10), new PageRange(11, 12));
    }

    @Test
    void nothingLeftWhenAllDone() {
        assertThat(BatchPlan.remaining(12, 5, 12)).isEmpty();
    }

    @Test
    void exactMultiple() {
        assertThat(BatchPlan.remaining(10, 5, 0)).containsExactly(new PageRange(1, 5), new PageRange(6, 10));
    }

    @Test
    void rejectsInvalidBatchSize() {
        assertThatThrownBy(() -> BatchPlan.remaining(10, 0, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
