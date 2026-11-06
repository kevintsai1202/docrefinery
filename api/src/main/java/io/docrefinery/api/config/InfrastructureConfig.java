package io.docrefinery.api.config;

import io.docrefinery.adapters.docling.DoclingAdapter;
import io.docrefinery.adapters.docling.DoclingSettings;
import io.docrefinery.core.parse.ParserAdapter;
import io.docrefinery.storage.s3.S3ObjectStore;
import io.docrefinery.storage.s3.S3Settings;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 外部依賴的 Bean 組裝：解析引擎、物件儲存、時鐘。各模組本身不含 Spring 設定，統一在這裡接線。
 */
@Configuration(proxyBeanMethods = false)
public class InfrastructureConfig {

    /** 解析引擎：M2a 只接 Docling（MinerU 不串接）。 */
    @Bean
    ParserAdapter parserAdapter(DocrefineryProperties props) {
        DocrefineryProperties.Docling d = props.docling();
        return DoclingAdapter.create(new DoclingSettings(d.baseUrl(), d.connectTimeout(), d.readTimeout(),
                d.tableMode(), d.documentTimeout()));
    }

    /** 物件儲存；啟動時確認 bucket 存在。 */
    @Bean
    S3ObjectStore objectStore(DocrefineryProperties props) {
        DocrefineryProperties.S3 s = props.s3();
        S3ObjectStore store = S3ObjectStore.create(new S3Settings(s.endpoint(), s.region(), s.accessKey(),
                s.secretKey(), s.bucket(), s.pathStyle(), s.createBucketIfMissing()));
        store.ensureBucket();
        return store;
    }

    /** 統一時間來源，測試可替換。 */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
