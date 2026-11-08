package io.docrefinery.api.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 多文件分批彙整的切批：依序裝箱、不超過每批上限；單一內容超過上限自成一批；編號（索引）維持全域順序。
 */
class ContextBatchesTest {

    @Test
    void packsInOrderUnderLimit() {
        List<List<Integer>> batches = ContextBatches.split(List.of(4000, 5000, 3000, 6000, 2000), 10_000);

        assertThat(batches).containsExactly(List.of(0, 1), List.of(2, 3), List.of(4));
    }

    @Test
    void oversizedContextIsItsOwnBatch() {
        assertThat(ContextBatches.split(List.of(2000, 15_000, 1000), 10_000))
                .containsExactly(List.of(0), List.of(1), List.of(2));
    }

    @Test
    void underLimitIsSingleBatch() {
        assertThat(ContextBatches.split(List.of(1000, 2000), 10_000)).containsExactly(List.of(0, 1));
        assertThat(ContextBatches.split(List.of(), 10_000)).isEmpty();
    }
}
