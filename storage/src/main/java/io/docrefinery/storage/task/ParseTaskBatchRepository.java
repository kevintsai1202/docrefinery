package io.docrefinery.storage.task;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 分批結果存取。
 */
public interface ParseTaskBatchRepository extends JpaRepository<ParseTaskBatchEntity, UUID> {

    /** 任務的所有批次，依序號排列。 */
    List<ParseTaskBatchEntity> findByTaskIdOrderByBatchNoAsc(UUID taskId);

    /** 刪除任務的所有批次（合併成功後呼叫）；以單一 DELETE 執行，須在交易內。 */
    @Modifying
    @Query("DELETE FROM ParseTaskBatchEntity b WHERE b.taskId = :taskId")
    void deleteByTaskId(@Param("taskId") UUID taskId);
}
