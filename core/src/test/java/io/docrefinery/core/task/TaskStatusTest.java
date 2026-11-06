package io.docrefinery.core.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * 解析任務狀態轉移規則。
 */
class TaskStatusTest {

    @Test
    void queuedCanOnlyStartParsing() {
        assertThat(TaskStatus.QUEUED.canTransitionTo(TaskStatus.PARSING)).isTrue();
        assertThat(TaskStatus.QUEUED.canTransitionTo(TaskStatus.PARSED)).isFalse();
        assertThat(TaskStatus.QUEUED.canTransitionTo(TaskStatus.FAILED)).isFalse();
    }

    /** 解析中可完成、失敗、退回排隊重試，或租約過期被其他 worker 重新認領（PARSING → PARSING）。 */
    @Test
    void parsingCanFinishFailRetryOrBeReclaimed() {
        assertThat(TaskStatus.PARSING.canTransitionTo(TaskStatus.PARSED)).isTrue();
        assertThat(TaskStatus.PARSING.canTransitionTo(TaskStatus.FAILED)).isTrue();
        assertThat(TaskStatus.PARSING.canTransitionTo(TaskStatus.QUEUED)).isTrue();
        assertThat(TaskStatus.PARSING.canTransitionTo(TaskStatus.PARSING)).isTrue();
    }

    @Test
    void terminalStatesCannotMove() {
        for (TaskStatus next : TaskStatus.values()) {
            assertThat(TaskStatus.PARSED.canTransitionTo(next)).isFalse();
            assertThat(TaskStatus.FAILED.canTransitionTo(next)).isFalse();
        }
        assertThat(TaskStatus.PARSED.isTerminal()).isTrue();
        assertThat(TaskStatus.FAILED.isTerminal()).isTrue();
        assertThat(TaskStatus.QUEUED.isTerminal()).isFalse();
    }

    @Test
    void requireTransitionRejectsIllegalMove() {
        assertThatThrownBy(() -> TaskStatus.PARSED.requireTransitionTo(TaskStatus.QUEUED))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PARSED")
                .hasMessageContaining("QUEUED");
    }
}
