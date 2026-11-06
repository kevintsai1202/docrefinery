package io.docrefinery.api.task;

import java.util.ArrayList;
import java.util.List;

/**
 * 分批解析的頁範圍規劃。
 */
public final class BatchPlan {

    private BatchPlan() {
    }

    /**
     * 列出尚未解析的批次。
     *
     * @param totalPages 總頁數
     * @param batchSize  每批頁數
     * @param pagesDone  已完成到第幾頁（重試時從下一頁續跑）
     */
    public static List<PageRange> remaining(int totalPages, int batchSize, int pagesDone) {
        if (batchSize < 1) {
            throw new IllegalArgumentException("每批頁數至少 1：" + batchSize);
        }
        List<PageRange> ranges = new ArrayList<>();
        for (int first = pagesDone + 1; first <= totalPages; first += batchSize) {
            ranges.add(new PageRange(first, Math.min(first + batchSize - 1, totalPages)));
        }
        return ranges;
    }
}
