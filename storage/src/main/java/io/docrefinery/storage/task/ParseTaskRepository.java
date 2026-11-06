package io.docrefinery.storage.task;

import io.docrefinery.core.task.TaskStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 解析任務存取。
 */
public interface ParseTaskRepository extends JpaRepository<ParseTaskEntity, UUID> {

    /**
     * 鎖定下一筆可處理的任務：排隊中，或解析中但租約已過期（worker 可能當掉）。
     * 以 {@code FOR UPDATE SKIP LOCKED} 讓多個 worker 並行時不會撿到同一筆。
     * <b>必須在交易內呼叫</b>，鎖在交易結束時釋放。
     *
     * @param now 判斷租約是否過期的時間點
     */
    @Query(value = """
            SELECT * FROM parse_task
            WHERE status = 'QUEUED'
               OR (status = 'PARSING' AND lease_expires_at < :now)
            ORDER BY created_at
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<ParseTaskEntity> lockNextClaimable(@Param("now") Instant now);

    /** 找同租戶、同雜湊、指定狀態中最早的任務（上傳去重用）。 */
    Optional<ParseTaskEntity> findFirstByTenantIdAndSourceSha256AndStatusInOrderByCreatedAtAsc(
            String tenantId, String sourceSha256, Collection<TaskStatus> statuses);
}
