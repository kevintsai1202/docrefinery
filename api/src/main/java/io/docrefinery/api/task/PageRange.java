package io.docrefinery.api.task;

/**
 * 頁範圍（1 起、含頭尾）。
 *
 * @param first 起始頁
 * @param last  結束頁
 */
public record PageRange(int first, int last) {

    public PageRange {
        if (first < 1 || last < first) {
            throw new IllegalArgumentException("頁範圍不合法：%d-%d".formatted(first, last));
        }
    }
}
