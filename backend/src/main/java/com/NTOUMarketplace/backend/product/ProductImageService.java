package com.NTOUMarketplace.backend.product;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ProductImageService {

    public static final long MAX_IMAGE_BYTES = 2L * 1024 * 1024;
    public static final String IMAGE_URL_PREFIX = "/api/products/images/";
    public static final Duration ORPHAN_GRACE_PERIOD = Duration.ofMinutes(30);
    private static final String ORDERS_COLLECTION = "orders";
    private static final Pattern IMAGE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]+$");

    private final MongoTemplate mongoTemplate;

    public ProductImageService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @PostConstruct
    void ensureIndexes() {
        mongoTemplate.indexOps(ProductImage.class).createIndex(
            new Index().on("sha256", Sort.Direction.ASC)
                .unique().named("product_images_sha256_unique")
        );
        mongoTemplate.indexOps(ProductImage.class).createIndex(
            new Index().on("createdAt", Sort.Direction.ASC)
                .named("product_images_created_at_idx")
        );
        mongoTemplate.indexOps(Product.class).createIndex(
            new Index().on("image", Sort.Direction.ASC)
                .named("products_image_idx")
        );
        mongoTemplate.indexOps(ORDERS_COLLECTION).createIndex(
            new Index().on("items.image", Sort.Direction.ASC)
                .named("orders_items_image_idx")
        );
    }

    public ProductImage saveImage(MultipartFile file, Long uploaderId) {
        if (uploaderId == null || uploaderId <= 0) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "請選擇要上傳的圖片檔案。");
        }
        if (file.getSize() > MAX_IMAGE_BYTES) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "圖片大小不可超過 2MB。");
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "無法讀取上傳的圖片檔案。");
        }

        if (bytes.length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "圖片檔案不可為空。");
        }
        if (bytes.length > MAX_IMAGE_BYTES) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "圖片大小不可超過 2MB。");
        }

        String contentType = detectContentType(bytes);
        if (contentType == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "僅支援 JPEG、PNG 或 WebP 格式的圖片。"
            );
        }

        String sha256 = sha256Hex(bytes);
        Instant now = Instant.now();
        ProductImage existing = findBySha256(sha256);
        if (existing != null) {
            // 重用既有圖片時刷新 createdAt，避免排程在表單尚未送出前誤刪該圖片
            refreshCreatedAt(existing.getId(), now);
            return existing;
        }

        try {
            return mongoTemplate.insert(
                new ProductImage(sha256, contentType, bytes, bytes.length, uploaderId, now)
            );
        } catch (DuplicateKeyException ex) {
            // 併發上傳相同圖片時直接回傳既有圖片並刷新寬限期
            ProductImage concurrent = findBySha256(sha256);
            if (concurrent != null) {
                refreshCreatedAt(concurrent.getId(), now);
                return concurrent;
            }
            throw ex;
        }
    }

    public ProductImage getImage(String id) {
        if (id == null || id.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到圖片。");
        }
        ProductImage image = mongoTemplate.findById(id.trim(), ProductImage.class);
        if (image == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到圖片。");
        }
        return image;
    }

    /**
     * 從商品圖片路徑（例如 /api/products/images/{id}）解析圖片 ID；格式不符時回傳 null。
     */
    public String extractImageId(String imageUrl) {
        if (imageUrl == null) {
            return null;
        }
        String trimmed = imageUrl.trim();
        if (!trimmed.startsWith(IMAGE_URL_PREFIX)) {
            return null;
        }
        String id = trimmed.substring(IMAGE_URL_PREFIX.length());
        return IMAGE_ID_PATTERN.matcher(id).matches() ? id : null;
    }

    /**
     * 集中檢查指定圖片 URL 是否仍被任何資料集合引用（包含商品、競標摘要與訂單）。
     */
    public boolean isImageInUse(String imageUrl) {
        String imageId = extractImageId(imageUrl);
        if (imageId == null) {
            return false;
        }
        String normalizedUrl = IMAGE_URL_PREFIX + imageId;
        if (mongoTemplate.exists(
            Query.query(Criteria.where("image").is(normalizedUrl)),
            Product.class
        )) {
            return true;
        }
        if (mongoTemplate.exists(Query.query(Criteria.where("image").is(normalizedUrl)), AuctionArchive.class)) {
            return true;
        }
        return mongoTemplate.exists(
            Query.query(Criteria.where("items.image").is(normalizedUrl)),
            ORDERS_COLLECTION
        );
    }

    /**
     * 若指定圖片已不被任何商品引用，立即從 product_images 刪除；相容 SHA-256 共用去重。
     */
    public boolean deleteIfUnused(String imageUrl) {
        String imageId = extractImageId(imageUrl);
        if (imageId == null) {
            return false;
        }
        String normalizedUrl = IMAGE_URL_PREFIX + imageId;
        if (isImageInUse(normalizedUrl)) {
            return false;
        }
        var result = mongoTemplate.remove(
            Query.query(Criteria.where("_id").is(imageId)),
            ProductImage.class
        );
        return result.getDeletedCount() > 0;
    }

    /**
     * 定期清理超過預設寬限期的孤兒圖片（包含上傳後放棄刊登或編輯失敗留下的圖片）。
     */
    public long cleanupOrphanImages() {
        return cleanupOrphanImages(ORPHAN_GRACE_PERIOD);
    }

    /**
     * 掃描建立時間早於 cutoff（或缺少 createdAt 的舊資料）且未被引用的圖片並刪除。
     * 只投影 _id 避免把圖片二進位資料讀進記憶體，刪除前再次以條件比對確保不誤刪剛被重用的圖片。
     */
    public long cleanupOrphanImages(Duration gracePeriod) {
        Duration effectiveGrace = (gracePeriod == null || gracePeriod.isNegative())
            ? Duration.ZERO
            : gracePeriod;
        Instant cutoff = Instant.now().minus(effectiveGrace);

        Criteria expiredOrLegacy = new Criteria().orOperator(
            Criteria.where("createdAt").lte(cutoff),
            Criteria.where("createdAt").exists(false),
            Criteria.where("createdAt").is(null)
        );

        Query candidateQuery = Query.query(expiredOrLegacy);
        candidateQuery.fields().include("_id");

        List<Document> candidates = mongoTemplate.find(
            candidateQuery,
            Document.class,
            "product_images"
        );
        if (candidates.isEmpty()) {
            return 0;
        }

        // 先一次性查出目前商品、競標摘要及訂單正在使用的所有圖片路徑，避免大量 N+1 查詢
        Set<String> referencedUrls = new HashSet<>(
            mongoTemplate.findDistinct(new Query(), "image", Product.class, String.class)
        );
        referencedUrls.addAll(
            mongoTemplate.findDistinct(new Query(), "items.image", ORDERS_COLLECTION, String.class)
        );

        referencedUrls.addAll(mongoTemplate.findDistinct(new Query(), "image", AuctionArchive.class, String.class));

        long deletedCount = 0;
        for (Document doc : candidates) {
            Object rawId = doc.get("_id");
            if (rawId == null) {
                continue;
            }
            String id = rawId.toString();
            String url = IMAGE_URL_PREFIX + id;
            if (referencedUrls.contains(url)) {
                continue;
            }
            // 刪除前再透過共用方法雙重確認未被引用，並以原子條件確保 createdAt 未在掃描期間被重用刷新
            if (isImageInUse(url)) {
                continue;
            }
            Query atomicDelete = Query.query(
                new Criteria().andOperator(
                    Criteria.where("_id").is(rawId),
                    expiredOrLegacy
                )
            );
            var result = mongoTemplate.remove(atomicDelete, "product_images");
            deletedCount += result.getDeletedCount();
        }
        return deletedCount;
    }

    private void refreshCreatedAt(String id, Instant now) {
        if (id == null || id.isBlank()) {
            return;
        }
        mongoTemplate.updateFirst(
            Query.query(Criteria.where("_id").is(id)),
            Update.update("createdAt", now),
            ProductImage.class
        );
    }

    private ProductImage findBySha256(String sha256) {
        return mongoTemplate.findOne(
            Query.query(Criteria.where("sha256").is(sha256)),
            ProductImage.class
        );
    }

    private static String detectContentType(byte[] data) {
        // JPEG: FF D8 FF
        if (data.length >= 3
                && (data[0] & 0xFF) == 0xFF
                && (data[1] & 0xFF) == 0xD8
                && (data[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (data.length >= 8
                && (data[0] & 0xFF) == 0x89
                && data[1] == 0x50
                && data[2] == 0x4E
                && data[3] == 0x47
                && data[4] == 0x0D
                && data[5] == 0x0A
                && data[6] == 0x1A
                && data[7] == 0x0A) {
            return "image/png";
        }
        // WebP: RIFF....WEBP
        if (data.length >= 12
                && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    private static String sha256Hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
