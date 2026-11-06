package io.docrefinery.api.task;

/**
 * 上傳登記結果。
 *
 * @param task 對應的任務
 * @param kind 處理方式
 */
public record UploadOutcome(TaskView task, Kind kind) {

    /** 上傳的處理方式。 */
    public enum Kind {
        /** 新建任務，排隊等待解析。 */
        QUEUED,
        /** 同檔已有進行中的任務，回傳該任務。 */
        ALREADY_QUEUED,
        /** 解析快取命中，直接完成。 */
        CACHE_HIT
    }
}
