package io.docrefinery.api.config;

import io.docrefinery.adapters.docling.DoclingAdapter;
import io.docrefinery.adapters.docling.DoclingSettings;
import io.docrefinery.api.project.ProfileCatalog;
import io.docrefinery.core.parse.ParserAdapter;
import io.docrefinery.storage.s3.S3ObjectStore;
import io.docrefinery.storage.s3.S3Settings;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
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

    /**
     * 領域設定（profiles/*.yaml）。目錄依序找 docrefinery.profiles.dir、./profiles、../profiles
     * （從專案根目錄或 api/ 啟動都找得到）；設定有誤則啟動失敗。
     */
    @Bean
    ProfileCatalog profileCatalog(DocrefineryProperties props) {
        String dir = props.profiles().dir();
        List<Path> candidates = dir.isBlank() ? List.of(Path.of("profiles"), Path.of("..", "profiles"))
                : List.of(Path.of(dir));
        Path found = candidates.stream().filter(Files::isDirectory).findFirst()
                .orElseThrow(() -> new IllegalStateException("找不到領域設定目錄，已找過：" + candidates));
        return ProfileCatalog.load(found);
    }

    /** 領域設定頁（自訂領域存資料庫，建立時掛到 ProfileCatalog）。設定清單啟動時就會讀自訂領域，所以要等資料表建好。 */
    @Bean
    @org.springframework.context.annotation.DependsOn("flywayInitializer")
    io.docrefinery.api.project.DomainService domainService(ProfileCatalog catalog,
            io.docrefinery.storage.domain.DomainProfileStore store, io.docrefinery.storage.table.TableFactStore facts,
            Clock clock) {
        return new io.docrefinery.api.project.DomainService(catalog, store, facts, clock);
    }

    /** 統一時間來源，測試可替換。 */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
