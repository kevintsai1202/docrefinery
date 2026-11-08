package io.docrefinery.api.config;

import io.docrefinery.api.settings.RuntimeSettings;
import io.docrefinery.api.vector.VectorSpaceService;
import io.docrefinery.storage.vector.VectorSpaceStore;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 向量空間（管理介面 3D 呈現）：切塊有變動時背景以 UMAP 重算座標。 */
@Configuration(proxyBeanMethods = false)
public class VectorSpaceConfig {

    @Bean
    VectorSpaceService vectorSpaceService(VectorSpaceStore store, Clock clock, RuntimeSettings settings,
                                          DocrefineryProperties props) {
        return new VectorSpaceService(store, clock, () -> props.worker().enabled() && settings.workerEnabled());
    }
}
