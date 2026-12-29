package com.NTOUMarketplace.backend.product;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import javax.imageio.ImageIO;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.mock.web.MockMultipartFile;
import com.NTOUMarketplace.backend.MongoIntegrationTest;

@SpringBootTest
class ProductImageCleanupTests extends MongoIntegrationTest {

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private ProductImageService imageService;

    @Autowired
    private ProductService productService;

    @BeforeEach
    void clearCollections() {
        mongoTemplate.getCollection("products").deleteMany(new Document());
        mongoTemplate.getCollection("product_images").deleteMany(new Document());
        mongoTemplate.getCollection("orders").deleteMany(new Document());
    }

    private MockMultipartFile fakePng(String name, byte marker) {
        // 使用可解碼的 PNG，像素相同時仍可驗證去重。
        var image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, marker);
        var bytes = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", bytes);
        } catch (IOException ex) {
            throw new AssertionError(ex);
        }
        return new MockMultipartFile("file", name, "image/png", bytes.toByteArray());
    }

    @Test
    void editingProductDeletesUnreferencedOldImageImmediately() {
        ProductImage oldImg = imageService.saveImage(fakePng("old.png", (byte) 1), 1L);
        ProductImage newImg = imageService.saveImage(fakePng("new.png", (byte) 2), 1L);
        String oldUrl = ProductImageService.IMAGE_URL_PREFIX + oldImg.getId();
        String newUrl = ProductImageService.IMAGE_URL_PREFIX + newImg.getId();

        Product created = productService.createProduct(
            1L, "direct", "測試耳機", "描述", List.of("校內面交"),
            oldUrl, List.of("電子"), 500, 2, null, null, null, null
        );

        assertTrue(imageService.isImageInUse(oldUrl));
        assertFalse(imageService.isImageInUse(newUrl));

        Product updated = productService.updateDirectProduct(
            created.getId(), 1L, "測試耳機(新)", "新描述", List.of("校內面交"),
            newUrl, List.of("電子"), 600, 3
        );

        assertEquals(newUrl, updated.getImage());
        assertFalse(imageService.isImageInUse(oldUrl));
        assertTrue(imageService.isImageInUse(newUrl));
        assertNull(mongoTemplate.findById(oldImg.getId(), ProductImage.class));
        assertNotNull(mongoTemplate.findById(newImg.getId(), ProductImage.class));
    }

    @Test
    void editingProductKeepsOldImageWhenSharedByAnotherProduct() {
        ProductImage sharedImg = imageService.saveImage(fakePng("shared.png", (byte) 3), 1L);
        ProductImage replacementImg = imageService.saveImage(fakePng("replace.png", (byte) 4), 1L);
        String sharedUrl = ProductImageService.IMAGE_URL_PREFIX + sharedImg.getId();
        String replacementUrl = ProductImageService.IMAGE_URL_PREFIX + replacementImg.getId();

        Product p1 = productService.createProduct(
            1L, "direct", "商品一", "", List.of("校內面交"),
            sharedUrl, List.of("電子"), 100, 1, null, null, null, null
        );
        productService.createProduct(
            2L, "direct", "商品二", "", List.of("校內面交"),
            sharedUrl, List.of("電子"), 200, 1, null, null, null, null
        );

        productService.updateDirectProduct(
            p1.getId(), 1L, "商品一(換圖)", "", List.of("校內面交"),
            replacementUrl, List.of("電子"), 150, 1
        );

        // 商品二仍使用 sharedUrl，因此不可刪除
        assertTrue(imageService.isImageInUse(sharedUrl));
        assertNotNull(mongoTemplate.findById(sharedImg.getId(), ProductImage.class));
        assertNotNull(mongoTemplate.findById(replacementImg.getId(), ProductImage.class));
    }

    @Test
    void editingProductWithoutNewImageKeepsOriginalImage() {
        ProductImage originalImg = imageService.saveImage(fakePng("orig.png", (byte) 5), 1L);
        String origUrl = ProductImageService.IMAGE_URL_PREFIX + originalImg.getId();

        Product created = productService.createProduct(
            1L, "direct", "原商品", "", List.of("校內面交"),
            origUrl, List.of("服飾"), 300, 1, null, null, null, null
        );

        Product updated = productService.updateDirectProduct(
            created.getId(), 1L, "改名不換圖", "更新描述", List.of("校內面交"),
            null, List.of("服飾"), 350, 2
        );

        assertEquals(origUrl, updated.getImage());
        assertNotNull(mongoTemplate.findById(originalImg.getId(), ProductImage.class));
    }

    @Test
    void keepsOldImageWhenReferencedByHistoricalOrder() {
        ProductImage oldImg = imageService.saveImage(fakePng("order-old.png", (byte) 6), 1L);
        ProductImage newImg = imageService.saveImage(fakePng("order-new.png", (byte) 7), 1L);
        String oldUrl = ProductImageService.IMAGE_URL_PREFIX + oldImg.getId();
        String newUrl = ProductImageService.IMAGE_URL_PREFIX + newImg.getId();

        Product created = productService.createProduct(
            1L, "direct", "已下單商品", "原描述", List.of("校內面交"),
            oldUrl, List.of("電子"), 500, 3, null, null, null, null
        );

        // 模擬歷史訂單保存了舊圖片快照於 orders.items.image
        mongoTemplate.getCollection("orders").insertOne(
            new Document("_id", "order-img-protect-1")
                .append("buyerId", 2L)
                .append("sellerId", 1L)
                .append("status", "processing")
                .append("items", List.of(
                    new Document("productId", created.getId())
                        .append("name", "已下單商品")
                        .append("image", oldUrl)
                        .append("unitPrice", 500)
                        .append("quantity", 1)
                ))
        );

        // 1. 賣家編輯商品換新圖：因歷史訂單仍引用舊圖，即時清理不得刪除舊圖
        productService.updateDirectProduct(
            created.getId(), 1L, "已下單商品(換圖)", "新描述", List.of("校內面交"),
            newUrl, List.of("電子"), 550, 2
        );
        assertTrue(imageService.isImageInUse(oldUrl));
        assertNotNull(mongoTemplate.findById(oldImg.getId(), ProductImage.class));
        assertNotNull(mongoTemplate.findById(newImg.getId(), ProductImage.class));

        // 2. 即使舊圖已超過寬限期，定期排程亦不得誤刪
        mongoTemplate.updateFirst(
            Query.query(Criteria.where("_id").is(oldImg.getId())),
            Update.update("createdAt", Instant.now().minus(Duration.ofHours(2))),
            ProductImage.class
        );
        long deleted = imageService.cleanupOrphanImages(Duration.ofMinutes(30));
        assertEquals(0L, deleted);
        assertNotNull(mongoTemplate.findById(oldImg.getId(), ProductImage.class));
    }

    @Test
    void scheduledCleanupRemovesOnlyExpiredOrLegacyOrphansAndRespectsGracePeriod() {
        ProductImage expiredOrphan = imageService.saveImage(fakePng("expired.png", (byte) 10), 1L);
        ProductImage freshOrphan = imageService.saveImage(fakePng("fresh.png", (byte) 11), 1L);
        ProductImage expiredInUse = imageService.saveImage(fakePng("inuse.png", (byte) 12), 1L);
        ProductImage reusedOld = imageService.saveImage(fakePng("reused.png", (byte) 13), 1L);

        Instant twoHoursAgo = Instant.now().minus(Duration.ofHours(2));
        for (String id : List.of(expiredOrphan.getId(), expiredInUse.getId(), reusedOld.getId())) {
            mongoTemplate.updateFirst(
                Query.query(Criteria.where("_id").is(id)),
                Update.update("createdAt", twoHoursAgo),
                ProductImage.class
            );
        }

        // 模擬缺少 createdAt 的舊版孤兒圖
        mongoTemplate.getCollection("product_images").insertOne(
            new Document("_id", "legacy-orphan-id")
                .append("sha256", "legacy-sha256")
                .append("contentType", "image/png")
                .append("data", new byte[] {1, 2, 3})
                .append("size", 3L)
                .append("uploaderId", 1L)
        );

        // expiredInUse 被商品引用
        productService.createProduct(
            1L, "direct", "有圖商品", "", List.of("校內面交"),
            ProductImageService.IMAGE_URL_PREFIX + expiredInUse.getId(),
            List.of("運動"), 400, 1, null, null, null, null
        );

        // 重複上傳與 reusedOld 相同的圖片，應刷新 createdAt 重新獲得寬限期
        ProductImage deduped = imageService.saveImage(fakePng("reused.png", (byte) 13), 2L);
        assertEquals(reusedOld.getId(), deduped.getId());

        long deleted = imageService.cleanupOrphanImages(Duration.ofMinutes(30));

        assertEquals(2L, deleted);
        assertNull(mongoTemplate.findById(expiredOrphan.getId(), ProductImage.class));
        assertNull(mongoTemplate.findById("legacy-orphan-id", ProductImage.class));
        assertNotNull(mongoTemplate.findById(freshOrphan.getId(), ProductImage.class));
        assertNotNull(mongoTemplate.findById(expiredInUse.getId(), ProductImage.class));
        assertNotNull(mongoTemplate.findById(reusedOld.getId(), ProductImage.class));
    }
}
