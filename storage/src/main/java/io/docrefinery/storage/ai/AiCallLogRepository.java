package io.docrefinery.storage.ai;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * AI 呼叫稽核紀錄存取。
 */
public interface AiCallLogRepository extends JpaRepository<AiCallLogEntity, UUID> {

    /** 某租戶在某供應商的呼叫次數。 */
    long countByTenantIdAndProvider(String tenantId, String provider);
}
