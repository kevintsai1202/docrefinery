package io.docrefinery.api.task;

import io.docrefinery.core.task.TaskStatus;
import io.docrefinery.storage.task.ParseTaskEntity;
import java.time.Instant;
import java.util.UUID;

/**
 * 任務狀態的對外表示（REST 回應）。
 *
 * @param id           任務 id
 * @param status       狀態
 * @param sourceName   原始檔名
 * @param sourceSha256 原始檔雜湊
 * @param totalPages   總頁數（非 PDF 或尚未讀取為 null）
 * @param pagesDone    已完成到第幾頁
 * @param attempts     已嘗試次數
 * @param maxAttempts  最多嘗試次數
 * @param lastError    最近一次錯誤
 * @param parsedDocumentId 解析結果 id（完成後才有；同內容的多次上傳共用）
 * @param createdAt    建立時間
 * @param updatedAt    最後更新時間
 */
public record TaskView(
        UUID id,
        TaskStatus status,
        String sourceName,
        String sourceSha256,
        Integer totalPages,
        int pagesDone,
        int attempts,
        int maxAttempts,
        String lastError,
        UUID parsedDocumentId,
        Instant createdAt,
        Instant updatedAt) {

    /** 由實體建立。 */
    public static TaskView of(ParseTaskEntity t) {
        return new TaskView(t.getId(), t.getStatus(), t.getSourceName(), t.getSourceSha256(), t.getTotalPages(),
                t.getPagesDone(), t.getAttempts(), t.getMaxAttempts(), t.getLastError(), t.getParsedDocumentId(),
                t.getCreatedAt(), t.getUpdatedAt());
    }
}
