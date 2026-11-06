package io.docrefinery.core.task;

import java.util.EnumSet;
import java.util.Set;

/**
 * 解析任務狀態。M2a 只涵蓋解析階段；清洗、入庫等後續狀態於 M3 加入。
 *
 * <pre>
 * QUEUED ──► PARSING ──► PARSED（終態）
 *              │  ├────► FAILED（終態，重試次數用完）
 *              │  ├────► QUEUED（失敗但仍可重試，已完成批次保留）
 *              └──┴────► PARSING（租約過期，被其他 worker 重新認領）
 * </pre>
 *
 * 快取命中時任務直接以 PARSED 建立，不經過轉移。
 */
public enum TaskStatus {
    QUEUED,
    PARSING,
    PARSED,
    FAILED;

    /** 是否為終態（不會再變動）。 */
    public boolean isTerminal() {
        return this == PARSED || this == FAILED;
    }

    /** 是否允許轉移到指定狀態。 */
    public boolean canTransitionTo(TaskStatus next) {
        return allowedNext().contains(next);
    }

    /**
     * 檢查轉移是否合法，不合法時丟出例外。狀態變更前一律呼叫，避免並行 worker 寫入不一致的狀態。
     *
     * @throws IllegalStateException 轉移不合法
     */
    public void requireTransitionTo(TaskStatus next) {
        if (!canTransitionTo(next)) {
            throw new IllegalStateException("任務狀態不可由 %s 轉為 %s".formatted(this, next));
        }
    }

    /** 各狀態允許的下一個狀態。 */
    private Set<TaskStatus> allowedNext() {
        return switch (this) {
            case QUEUED -> EnumSet.of(PARSING);
            case PARSING -> EnumSet.of(PARSING, QUEUED, PARSED, FAILED);
            case PARSED, FAILED -> EnumSet.noneOf(TaskStatus.class);
        };
    }
}
