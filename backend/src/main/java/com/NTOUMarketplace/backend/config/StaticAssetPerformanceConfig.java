package com.NTOUMarketplace.backend.config;

import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 針對靜態前端資源（JS / CSS / 圖片）啟用 304 條件快取（must-revalidate），
 * 減少跨頁切換時重複下載靜態檔案，同時不影響 /api/** 與 HTML 的安全快取策略。
 */
@Configuration
@ConditionalOnProperty(name = "app.static-cache.enabled", havingValue = "true", matchIfMissing = true)
public class StaticAssetPerformanceConfig implements WebMvcConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        CacheControl revalidatingPublicCache = CacheControl
            .maxAge(0, TimeUnit.SECONDS)
            .cachePublic()
            .mustRevalidate();

        registry.addResourceHandler("/javascripts/**")
            .addResourceLocations("classpath:/static/javascripts/")
            .setCacheControl(revalidatingPublicCache)
            .setUseLastModified(true);

        registry.addResourceHandler("/*.css")
            .addResourceLocations("classpath:/static/")
            .setCacheControl(revalidatingPublicCache)
            .setUseLastModified(true);

        registry.addResourceHandler("/image/**")
            .addResourceLocations("classpath:/static/image/")
            .setCacheControl(revalidatingPublicCache)
            .setUseLastModified(true);
    }
}
