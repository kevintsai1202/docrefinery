package io.docrefinery.storage.project;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 專案存取。
 */
public interface ProjectRepository extends JpaRepository<ProjectEntity, UUID> {

    /** 租戶的專案，依建立時間排序。 */
    List<ProjectEntity> findByTenantIdOrderByCreatedAtAsc(String tenantId);

    Optional<ProjectEntity> findByIdAndTenantId(UUID id, String tenantId);

    boolean existsByTenantIdAndName(String tenantId, String name);
}
