package io.docrefinery.api.task;

import io.docrefinery.storage.task.ParseTaskEntity;
import java.util.UUID;

/**
 * 已認領的任務快照。worker 在交易外只持有這份不可變資料，不持有 JPA 實體
 * （避免把 @Version 實體帶過外部 HTTP 呼叫後再存回）。
 *
 * @param id           任務 id
 * @param tenantId     租戶
 * @param sourceName   原始檔名
 * @param sourceSha256 原始檔雜湊
 * @param contentType  MIME 類型
 * @param objectKey    原始檔在物件儲存的鍵
 * @param batchSize    每批頁數
 * @param totalPages   總頁數；尚未讀取或非 PDF 為 null
 * @param pagesDone    已完成到第幾頁
 * @param attempt      本次是第幾次嘗試
 */
public record ClaimedTask(
        UUID id,
        String tenantId,
        String sourceName,
        String sourceSha256,
        String contentType,
        String objectKey,
        int batchSize,
        Integer totalPages,
        int pagesDone,
        int attempt) {

    /** 由實體建立快照。 */
    static ClaimedTask of(ParseTaskEntity t) {
        return new ClaimedTask(t.getId(), t.getTenantId(), t.getSourceName(), t.getSourceSha256(),
                t.getContentType(), t.getObjectKey(), t.getBatchSize(), t.getTotalPages(), t.getPagesDone(),
                t.getAttempts());
    }
}
