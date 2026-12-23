package com.NTOUMarketplace.backend.product;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定期回收超過寬限期且未被引用的孤兒商品圖片（例如上傳圖片後放棄刊登或編輯失敗留下的檔案）。
 */
@Component
@ConditionalOnProperty(
    name = "product.image.cleanup.enabled",
    havingValue = "true",
    matchIfMissing = true
)
public class ProductImageCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(ProductImageCleanupScheduler.class);
    private final ProductImageService imageService;

    public ProductImageCleanupScheduler(ProductImageService imageService) {
        this.imageService = imageService;
    }

    @Scheduled(
        fixedDelayString = "${product.image.cleanup-interval-ms:1800000}",
        initialDelayString = "${product.image.cleanup-initial-delay-ms:1800000}"
    )
    public void cleanupOrphanImages() {
        try {
            long removed = imageService.cleanupOrphanImages();
            if (removed > 0) {
                log.info("定期排程已清理 {} 張未被引用的孤兒商品圖片", removed);
            }
        } catch (RuntimeException ex) {
            log.warn("定期清理孤兒商品圖片時發生錯誤", ex);
        }
    }
}
