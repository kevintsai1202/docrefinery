package io.docrefinery.api.config;

import io.docrefinery.api.audit.AuditScheduler;
import io.docrefinery.api.audit.AuditService;
import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.llm.jev.JevClient;
import io.docrefinery.storage.audit.AuditStore;
import io.docrefinery.storage.table.TableFactStore;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 稽核（第一項：表內加總一致性）：程式檢查＋Jev 判斷原因，資料指紋變動時背景重跑。
 */
@Configuration(proxyBeanMethods = false)
public class AuditConfig {

    @Bean
    AuditService auditService(AuditStore store, TableFactStore tables, ObjectProvider<JevClient> jev,
                              RuntimeSettings settings, Clock clock) {
        return new AuditService(store, tables, jev.getIfAvailable(), settings, clock);
    }

    @Bean
    AuditScheduler auditScheduler(AuditService audit, RuntimeSettings settings, DocrefineryProperties props) {
        return new AuditScheduler(audit, () -> props.worker().enabled() && settings.workerEnabled());
    }
}
