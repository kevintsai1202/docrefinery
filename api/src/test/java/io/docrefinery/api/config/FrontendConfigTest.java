package io.docrefinery.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;

/**
 * 前端路由的後備：實際檔案照常回傳；沒有副檔名的路徑（前端路由）回 index.html；缺少的 js 等檔案回 null（404）。
 * 需要 static/app/index.html 存在（frontend 建置輸出已提交）。
 */
class FrontendConfigTest {

    private final FrontendConfig.SpaFallbackResolver resolver = new FrontendConfig.SpaFallbackResolver();
    private final Resource location = new ClassPathResource(FrontendConfig.LOCATION);

    /** 呼叫受保護的 getResource（同套件可見）。 */
    private Resource resolve(String path) throws IOException {
        return resolver.getResource(path, location);
    }

    @Test
    void servesFilesAndFallsBackForRoutes() throws IOException {
        assertThat(resolve("index.html")).isNotNull();
        assertThat(resolve("query").getFilename()).isEqualTo("index.html");
        assertThat(resolve("projects/abc/runs").getFilename()).isEqualTo("index.html");
        assertThat(resolve("assets/missing-123.js")).isNull();
    }
}
