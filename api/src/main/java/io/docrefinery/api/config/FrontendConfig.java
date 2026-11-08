package io.docrefinery.api.config;

import java.io.IOException;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

/**
 * 新版前端（React，原始碼在 frontend/，建置輸出在 static/app/）：/app/** 先找實際檔案（js、css、字型），
 * 找不到且不是檔案（路徑最後一段沒有副檔名）就回 index.html，讓前端路由處理（重新整理 /app/query 不會 404）。
 */
@Configuration(proxyBeanMethods = false)
public class FrontendConfig implements WebMvcConfigurer {

    /** 前端建置輸出的位置。 */
    static final String LOCATION = "static/app/";

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/app", "/app/", "/app/**")
                .addResourceLocations("classpath:/" + LOCATION)
                .resourceChain(true)
                .addResolver(new SpaFallbackResolver());
    }

    /** 找不到檔案時回 index.html（有副檔名的仍回 404，避免把缺少的 js 當成頁面）。 */
    static final class SpaFallbackResolver extends PathResourceResolver {
        @Override
        protected Resource getResource(String resourcePath, Resource location) throws IOException {
            Resource found = super.getResource(resourcePath, location);
            if (found != null) {
                return found;
            }
            String last = resourcePath.substring(resourcePath.lastIndexOf('/') + 1);
            if (last.contains(".")) {
                return null;
            }
            Resource index = new ClassPathResource(LOCATION + "index.html");
            return index.exists() ? index : null;
        }
    }
}
