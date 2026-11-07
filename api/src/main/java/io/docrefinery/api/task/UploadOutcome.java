package io.docrefinery.api.task;

import java.util.UUID;

/**
 * 上傳登記結果。
 *
 * @param documentId 這次上傳建立的文件 id
 * @param projectId  所屬專案
 * @param task       對應的任務（可能與其他上傳共用）
 * @param kind       處理方式
 */
public record UploadOutcome(UUID documentId, UUID projectId, TaskView task, Kind kind) {

    /** 上傳的處理方式。 */
    public enum Kind {
        /** 新建任務，排隊等待解析。 */
        QUEUED,
        /** 同檔已有進行中的任務，回傳該任務。 */
        ALREADY_QUEUED,
        /** 解析快取命中，直接完成。 */
        CACHE_HIT,
        /** 同專案已有同內容的文件：不新增，回傳既有文件（原則：重複檔案不上傳）。 */
        DUPLICATE
    }
}
