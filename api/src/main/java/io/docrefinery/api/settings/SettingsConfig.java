package io.docrefinery.api.settings;

import io.docrefinery.api.config.AiProperties;
import io.docrefinery.api.config.DocrefineryProperties;
import io.docrefinery.storage.setting.SettingStore;
import java.time.Clock;
import org.springframework.boot.servlet.autoconfigure.MultipartProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 執行期設定的 Bean 組裝。
 */
@Configuration(proxyBeanMethods = false)
public class SettingsConfig {

    /** 設定清單；上傳上限的硬上限取自 spring.servlet.multipart.max-file-size。 */
    @Bean
    SettingsRegistry settingsRegistry(DocrefineryProperties props, AiProperties ai, MultipartProperties multipart,
            io.docrefinery.api.project.ProfileCatalog profiles, io.docrefinery.api.project.DomainService domains) {
        SettingsRegistry registry = new SettingsRegistry(props, ai, multipart.getMaxFileSize());
        // 每個領域一組表格規則（設定頁可調整）；自訂領域預設用它沿用的內建領域的規則
        profiles.all().forEach(p -> registry.addTableRules(p.id(), p.name(), profiles.templateDomain(p.id())));
        // 設定頁新增或改名的領域立即登記，不必重啟
        domains.onSaved(v -> registry.addTableRules(v.id(), v.name(), v.builtin() ? v.id() : v.baseDomain()));
        return registry;
    }

    /** 背景工作每輪上限接上設定頁（每輪讀取）。 */
    @Bean
    org.springframework.boot.ApplicationRunner workerLoopSettings(RuntimeSettings settings) {
        return args -> {
            io.docrefinery.api.config.WorkerLoop.configure(() -> settings.getInt("worker.max-per-tick", null));
            io.docrefinery.api.config.WorkerLoop.configureConcurrency(
                    stage -> settings.getInt("worker.concurrency." + stage, null));
        };
    }

    @Bean
    RuntimeSettings runtimeSettings(SettingsRegistry registry, SettingStore store, Clock clock,
            DocrefineryProperties props) {
        return new RuntimeSettings(registry, store, clock, props.tenant());
    }
}
