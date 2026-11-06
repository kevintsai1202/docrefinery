package io.docrefinery.storage.project;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 專案議題存取。
 */
public interface ProjectTopicRepository extends JpaRepository<ProjectTopicEntity, UUID> {

    List<ProjectTopicEntity> findByProjectIdOrderByOrdinalAsc(UUID projectId);

    /** 刪除專案的全部議題（整批取代時先刪）；須在交易內，且先 flush 才能再插入同名議題。 */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ProjectTopicEntity t WHERE t.projectId = :projectId")
    void deleteByProjectId(@Param("projectId") UUID projectId);
}
