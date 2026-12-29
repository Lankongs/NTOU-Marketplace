package com.NTOUMarketplace.backend.product;

import com.NTOUMarketplace.backend.notification.Notification;
import com.NTOUMarketplace.backend.notification.NotificationType;
import com.NTOUMarketplace.backend.notification.OrderNotificationStream;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import com.NTOUMarketplace.backend.moderation.TradingGuard;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * 商品基本管理服務：負責商品刊登、直購編輯、查詢與賣家上下架狀態轉換。
 * 競標出價與結標邏輯獨立由 AuctionService 負責。
 */
@Service
public class ProductService {

    private static final Logger log = LoggerFactory.getLogger(ProductService.class);
    private static final Pattern PRODUCT_IMAGE_PATH = Pattern.compile("^/api/products/images/[A-Za-z0-9_-]+$");

    @Autowired(required = false)
    private OrderNotificationStream noticeStream;

    private final ProductRepository productRepository;
    private final ProductQueryRepository queryRepository;
    private final MongoTemplate mongoTemplate;
    private final ProductImageService imageService;
    private final DirectProductStreamService directProductStreamService;
    private final AuctionStreamService auctionStreamService;
    private final ProductCatalogStreamService productCatalogStreamService;

    public ProductService(
            ProductRepository productRepository,
            ProductQueryRepository queryRepository,
            MongoTemplate mongoTemplate,
            ProductImageService imageService,
            DirectProductStreamService directProductStreamService) {
        this(
            productRepository,
            queryRepository,
            mongoTemplate,
            imageService,
            directProductStreamService,
            null,
            null
        );
    }

    @Autowired
    public ProductService(
            ProductRepository productRepository,
            ProductQueryRepository queryRepository,
            MongoTemplate mongoTemplate,
            ProductImageService imageService,
            DirectProductStreamService directProductStreamService,
            AuctionStreamService auctionStreamService,
            ProductCatalogStreamService productCatalogStreamService) {
        this.productRepository = productRepository;
        this.queryRepository = queryRepository;
        this.mongoTemplate = mongoTemplate;
        this.imageService = imageService;
        this.directProductStreamService = directProductStreamService;
        this.auctionStreamService = auctionStreamService;
        this.productCatalogStreamService = productCatalogStreamService;
    }

    @org.springframework.transaction.annotation.Transactional(transactionManager = "mongoTransactionManager")
    public Product createProduct(
            Long sellerId,
            String type,
            String name,
            String desc,
            List<String> shipping,
            String image,
            List<String> tags,
            Integer price,
            Integer quantity,
            Integer startPrice,
            Integer bidIncrement,
            Instant endTime,
            Integer restrictedMinutes) {
        return createProduct(sellerId, type, name, desc, shipping, image, tags,
                price, quantity, startPrice, bidIncrement, endTime, restrictedMinutes, null);
    }

    @org.springframework.transaction.annotation.Transactional(transactionManager = "mongoTransactionManager")
    public Product createProduct(
            Long sellerId,
            String type,
            String name,
            String desc,
            List<String> shipping,
            String image,
            List<String> tags,
            Integer price,
            Integer quantity,
            Integer startPrice,
            Integer bidIncrement,
            Instant endTime,
            Integer restrictedMinutes,
            List<String> additionalImages) {

        requireAuthenticatedSeller(sellerId);
        TradingGuard.requireActive(mongoTemplate, sellerId);

        String normalizedType = normalize(type);
        if (!"direct".equals(normalizedType) && !"auction".equals(normalizedType)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "商品類型必須為 direct 或 auction。");
        }

        String normalizedName = requireName(name);
        String normalizedDesc = normalizeDesc(desc);
        List<String> normalizedShipping = requireShipping(shipping);
        List<String> normalizedTags = requireTags(tags);
        String normalizedImage = validateImagePath(image == null ? "" : image, true);
        List<String> extras = validateAdditionalImages(normalizedImage, additionalImages);

        if ("direct".equals(normalizedType)) {
            validateDirectPricing(price, quantity);
            Product created = productRepository.insert(Product.createDirect(
                sellerId, normalizedName, normalizedDesc,
                normalizedShipping, normalizedImage, normalizedTags,
                price, quantity
            ).withAdditionalImages(extras));
            TradingGuard.afterCommit(() -> broadcastCatalogUpsertSafely(created));
            return created;
        }

        requireAuctionDescription(normalizedDesc);
        int normalizedRestricted = validateAuctionFields(startPrice, bidIncrement, endTime, restrictedMinutes, true);
        Product created = productRepository.insert(Product.createAuction(
            sellerId, normalizedName, normalizedDesc,
            normalizedShipping, normalizedImage, normalizedTags,
            startPrice, bidIncrement, endTime, normalizedRestricted
        ).withAdditionalImages(extras));
        TradingGuard.afterCommit(() -> broadcastCatalogUpsertSafely(created));
        return created;
    }

    @org.springframework.transaction.annotation.Transactional(transactionManager = "mongoTransactionManager")
    public Product updateDirectProduct(
            String productId,
            Long sellerId,
            String name,
            String desc,
            List<String> shipping,
            String image,
            List<String> tags,
            Integer price,
            Integer quantity) {
        return updateProduct(
            productId,
            sellerId,
            name,
            desc,
            shipping,
            image,
            tags,
            price,
            quantity,
            null,
            null,
            null,
            null
        );
    }

    @org.springframework.transaction.annotation.Transactional(transactionManager = "mongoTransactionManager")
    public Product updateProduct(
            String productId,
            Long sellerId,
            String name,
            String desc,
            List<String> shipping,
            String image,
            List<String> tags,
            Integer price,
            Integer quantity,
            Integer startPrice,
            Integer bidIncrement,
            Instant endTime,
            Integer restrictedMinutes) {
        return updateProduct(productId, sellerId, name, desc, shipping, image, tags,
                price, quantity, startPrice, bidIncrement, endTime, restrictedMinutes, null);
    }

    @org.springframework.transaction.annotation.Transactional(transactionManager = "mongoTransactionManager")
    public Product updateProduct(
            String productId,
            Long sellerId,
            String name,
            String desc,
            List<String> shipping,
            String image,
            List<String> tags,
            Integer price,
            Integer quantity,
            Integer startPrice,
            Integer bidIncrement,
            Instant endTime,
            Integer restrictedMinutes,
            List<String> additionalImages) {

        requireAuthenticatedSeller(sellerId);
        TradingGuard.requireActive(mongoTemplate, sellerId);

        String normalizedId = normalize(productId);
        if (normalizedId == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到商品");
        }

        String normalizedName = requireName(name);
        String normalizedDesc = normalizeDesc(desc);
        List<String> normalizedShipping = requireShipping(shipping);
        List<String> normalizedTags = requireTags(tags);

        Product existing = productRepository.findById(normalizedId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到商品"));

        if (existing.getSellerId() == null || !existing.getSellerId().equals(sellerId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "你沒有權限修改這項商品");
        }

        // 未更換圖片時沿用原圖，不要求舊商品重新上傳。
        String normalizedImage = image == null ? null : validateImagePath(image, true);
        // 省略附圖時保留舊資料，空陣列才代表移除全部附圖。
        String cover = normalizedImage == null ? existing.getImage() : normalizedImage;
        List<String> extras = additionalImages == null ? null : validateAdditionalImages(cover, additionalImages);
        if (extras == null && !existing.getAdditionalImages().isEmpty()
                && (cover == null || cover.isBlank() || existing.getAdditionalImages().contains(cover))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "封面不可與附圖重複。");
        }
        if (existing.isStrictListing() && "auction".equals(existing.getType())) {
            requireAuctionDescription(normalizedDesc);
        }
        if ("direct".equals(existing.getType())) {
            return updateDirectProductInternal(
                normalizedId,
                sellerId,
                normalizedName,
                normalizedDesc,
                normalizedShipping,
                normalizedImage,
                extras,
                normalizedTags,
                price,
                quantity
            );
        }

        if ("auction".equals(existing.getType())) {
            return updateAuctionProductInternal(
                existing,
                normalizedId,
                sellerId,
                normalizedName,
                normalizedDesc,
                normalizedShipping,
                normalizedImage,
                extras,
                normalizedTags,
                startPrice,
                bidIncrement,
                endTime,
                restrictedMinutes
            );
        }

        throw new ResponseStatusException(HttpStatus.CONFLICT, "商品目前的狀態不允許此操作");
    }

    private Product updateDirectProductInternal(
            String normalizedId,
            Long sellerId,
            String normalizedName,
            String normalizedDesc,
            List<String> normalizedShipping,
            String normalizedImage,
            List<String> extras,
            List<String> normalizedTags,
            Integer price,
            Integer quantity) {
        validateDirectPricing(price, quantity);

        // 原子比對商品 ID、賣家 ID、直購類型且非已售出（販售中、已下架與舊資料皆可編輯）
        Query query = Query.query(
            Criteria.where("_id").is(normalizedId)
                .and("sellerId").is(sellerId)
                .and("type").is("direct")
                .and("status").ne("sold")
        );

        Update update = new Update()
            .set("name", normalizedName)
            .set("desc", normalizedDesc)
            .set("shipping", normalizedShipping)
            .set("tags", normalizedTags)
            .set("price", price)
            .set("quantity", quantity);

        if (extras != null) update.set("additionalImages", extras);
        if (normalizedImage != null) {
            update.set("image", normalizedImage);
        }

        // 使用 returnNew(false) 原子取得更新前的文件，精準取得被替換前的舊圖片路徑
        Product beforeUpdate = mongoTemplate.findAndModify(
            query,
            update,
            FindAndModifyOptions.options().returnNew(false),
            Product.class
        );

        if (beforeUpdate != null) {
            TradingGuard.afterCommit(() -> cleanupReplacedImages(beforeUpdate, normalizedImage, extras));
            Product updated = productRepository.findById(normalizedId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到商品"));
            notifyPriceDrop(beforeUpdate, updated);
            TradingGuard.afterCommit(() -> {
                broadcastDirectStockSafely(updated);
                if (!"delisted".equals(updated.getStatus())) {
                    broadcastCatalogUpsertSafely(updated);
                }
            });
            return updated;
        }

        throwProductUpdateFailure(normalizedId, sellerId);
        return null; // unreachable
    }

    private Product updateAuctionProductInternal(
            Product existing,
            String normalizedId,
            Long sellerId,
            String normalizedName,
            String normalizedDesc,
            List<String> normalizedShipping,
            String normalizedImage,
            List<String> extras,
            List<String> normalizedTags,
            Integer startPrice,
            Integer bidIncrement,
            Instant endTime,
            Integer restrictedMinutes) {

        boolean isDelisted = "delisted".equals(existing.getStatus());
        Update update = new Update()
            .set("name", normalizedName)
            .set("desc", normalizedDesc)
            .set("shipping", normalizedShipping)
            .set("tags", normalizedTags);

        if (extras != null) update.set("additionalImages", extras);
        if (normalizedImage != null) {
            update.set("image", normalizedImage);
        }

        Query query;
        if (isDelisted) {
            int normalizedRestricted = validateAuctionFields(startPrice, bidIncrement, endTime,
                    restrictedMinutes == null ? existing.getRestrictedMinutes() : restrictedMinutes, existing.isStrictListing());
            query = Query.query(
                Criteria.where("_id").is(normalizedId)
                    .and("sellerId").is(sellerId)
                    .and("type").is("auction")
                    .and("status").is("delisted")
                    .and("auctionHold").ne(true)
            );
            update
                .set("startPrice", startPrice)
                .set("currentPrice", startPrice)
                .set("bidIncrement", bidIncrement)
                .set("endTime", endTime)
                .set("restrictedMinutes", normalizedRestricted)
                .set("bidCount", 0)
                .set("highestBidderId", null)
                .set("participantIds", List.of())
                .set("auctionClosed", false)
                .set("auctionOrdered", false);
        } else {
            Instant now = Instant.now();
            query = Query.query(
                new Criteria().andOperator(
                    Criteria.where("_id").is(normalizedId),
                    Criteria.where("sellerId").is(sellerId),
                    Criteria.where("type").is("auction"),
                    new Criteria().orOperator(
                        Criteria.where("status").is("selling"),
                        Criteria.where("status").exists(false),
                        Criteria.where("status").is(null)
                    ),
                    Criteria.where("auctionClosed").ne(true),
                    Criteria.where("endTime").gt(now)
                )
            );
        }

        Product beforeUpdate = mongoTemplate.findAndModify(
            query,
            update,
            FindAndModifyOptions.options().returnNew(false),
            Product.class
        );

        if (beforeUpdate != null) {
            if (isDelisted) AuctionArchive.preserve(mongoTemplate, beforeUpdate);
            TradingGuard.afterCommit(() -> cleanupReplacedImages(beforeUpdate, normalizedImage, extras));
            Product updated = productRepository.findById(normalizedId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到商品"));
            if (!"delisted".equals(updated.getStatus())) {
                TradingGuard.afterCommit(() -> {
                    broadcastAuctionUpdatedSafely(updated);
                    broadcastCatalogUpsertSafely(updated);
                });
            }
            return updated;
        }

        throwProductUpdateFailure(normalizedId, sellerId);
        return null; // unreachable
    }

    @org.springframework.transaction.annotation.Transactional(transactionManager = "mongoTransactionManager")
    public Product republish(String sourceId, Long sellerId, ProductController.CreateProductRequest body) {
        requireAuthenticatedSeller(sellerId);
        if (!"auction".equals(body.type())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "重新刊登限競標商品");
        }
        var source = Query.query(Criteria.where("_id").is(sourceId).and("sellerId").is(sellerId)
                .and("type").is("auction").and("status").is("delisted")
                .and("auctionHold").ne(true).and("auctionOrdered").ne(true).and("republished").ne(true));
        // 若後續一般刊登驗證或停權檢查失敗，原場次標記也一起回滾。
        if (mongoTemplate.findAndModify(source, new Update().set("republished", true), Product.class) == null
                || mongoTemplate.exists(Query.query(Criteria.where("_id").is(sourceId)), AuctionAward.class)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "原場次不可重新刊登或已使用過，請重新整理個人賣場");
        }
        return createProduct(sellerId, "auction", body.name(), body.desc(), body.shipping(), body.image(),
                body.tags(), null, null, body.startPrice(), body.bidIncrement(), body.endTime(), body.restrictedMinutes(), body.additionalImages());
    }

    public List<Product> getProductsBySellerId(Long sellerId) {
        return productRepository.findBySellerId(sellerId);
    }

    public Product getProductById(String productId, Long requesterId) {
        String normalizedId = normalize(productId);
        if (normalizedId == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到商品");
        }

        Product product = productRepository.findById(normalizedId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到商品"));

        // 已下架商品僅允許賣家本人查詢，訪客或其他會員一律回傳 404
        if ("delisted".equals(product.getStatus())) {
            if (requesterId == null
                    || product.getSellerId() == null
                    || !product.getSellerId().equals(requesterId)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到商品");
            }
        }

        return product;
    }

    public List<Product> getAllProducts() {
        return queryRepository.search(null, null, null, null, null);
    }

    public List<Product> searchProducts(String keyword) {
        return searchProducts(keyword, null, null, null, null);
    }

    public List<Product> searchProducts(
            String keyword, String type, String tag, String sort, String status) {

        keyword = normalize(keyword);
        type = normalize(type);
        tag = normalize(tag);
        sort = normalize(sort);
        status = normalize(status);

        if (type != null && !type.equals("direct") && !type.equals("auction")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "type 必須是 direct 或 auction");
        }
        if (sort != null && !sort.equals("price_asc") && !sort.equals("price_desc")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "sort 必須是 price_asc 或 price_desc");
        }
        if ("delisted".equals(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "已下架商品只能透過賣家商品管理 API 查詢");
        }
        if (status != null && !status.equals("selling") && !status.equals("sold")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "status 必須是 selling 或 sold");
        }

        return queryRepository.search(keyword, type, tag, sort, status);
    }

    @org.springframework.transaction.annotation.Transactional(transactionManager = "mongoTransactionManager")
    public Product changeStatus(
            String productId,
            Long sellerId,
            String expectedStatus,
            String newStatus) {

        boolean delist = expectedStatus.equals("selling") && newStatus.equals("delisted");
        boolean relist = expectedStatus.equals("delisted") && newStatus.equals("selling");
        if (!delist && !relist) {
            throw new IllegalArgumentException("不允許的商品狀態轉換");
        }

        Query query = Query.query(
            Criteria.where("_id").is(productId)
                .and("sellerId").is(sellerId)
                .and("status").is(expectedStatus)
        );
        if (relist) {
            TradingGuard.requireActive(mongoTemplate, sellerId);
            query.addCriteria(Criteria.where("auctionClosed").ne(true));
        } else {
            query.addCriteria(Criteria.where("highestBidderId").is(null));
        }
        // 競標場次不重用 ID，僅直購能原地切換上下架。
        query.addCriteria(Criteria.where("type").is("direct"));
        Update update = new Update().set("status", newStatus);

        Product updated = mongoTemplate.findAndModify(
            query,
            update,
            FindAndModifyOptions.options().returnNew(true),
            Product.class
        );
        if (updated != null) {
            if ("delisted".equals(updated.getStatus())) {
                TradingGuard.afterCommit(() -> {
                    if ("direct".equals(updated.getType())) {
                        broadcastDirectEndedSafely(updated);
                    }
                    broadcastCatalogRemoveSafely(updated);
                });
            } else if ("selling".equals(updated.getStatus())) {
                TradingGuard.afterCommit(() -> broadcastCatalogUpsertSafely(updated));
            }
            return updated;
        }

        Product product = productRepository.findById(productId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到商品"));

        if (product.getSellerId() == null || !product.getSellerId().equals(sellerId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "你沒有權限修改這項商品");
        }
        if (delist && "auction".equals(product.getType())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "競標中商品不可下架");
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "商品目前的狀態不允許此操作");
    }

    // ===== 共用欄位驗證與清理輔助方法 =====

    private void requireAuthenticatedSeller(Long sellerId) {
        if (sellerId == null || sellerId <= 0) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }
    }

    private String requireName(String name) {
        String normalized = normalize(name);
        if (normalized == null || normalized.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "商品名稱不可為空白，且長度不可超過 100 字。");
        }
        return normalized;
    }

    private String normalizeDesc(String desc) {
        String normalized = desc == null ? "" : desc.trim();
        if (normalized.length() > 2000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "商品介紹不可超過 2000 字。");
        }
        return normalized;
    }

    private List<String> requireShipping(List<String> shipping) {
        List<String> normalized = normalizeList(shipping);
        if (normalized.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "請至少選擇一種運送方式。");
        }
        return normalized;
    }

    private List<String> requireTags(List<String> tags) {
        List<String> normalized = normalizeList(tags);
        if (normalized.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "請至少選擇一個商品標籤。");
        }
        return normalized;
    }

    private void cleanupReplacedImages(Product before, String cover, List<String> extras) {
        cleanupReplacedImage(before.getImage(), cover);
        if (extras != null) {
            for (String old : before.getAdditionalImages()) {
                if (!extras.contains(old)) cleanupReplacedImage(old, "");
            }
        }
    }

    List<String> validateAdditionalImages(String cover, List<String> paths) {
        if (paths == null || paths.isEmpty()) return List.of();
        if (cover == null || cover.isBlank() || paths.size() > 4) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "商品須有封面，含封面最多 5 張。");
        }
        var extras = new java.util.ArrayList<String>();
        for (String path : paths) {
            if (path == null || cover.equals(path.trim()) || extras.contains(path.trim())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "請選擇不同的商品圖片。");
            }
            extras.add(validateImagePath(path, true));
        }
        return List.copyOf(extras);
    }

    private String validateImagePath(String image, boolean strict) {
        String normalized = image.trim();
        if (normalized.isEmpty()) {
            if (!strict) return normalized;
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "請上傳商品圖片。");
        }
        if (!PRODUCT_IMAGE_PATH.matcher(normalized).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "商品圖片路徑格式不正確。");
        }
        String imageId = normalized.substring(ProductImageService.IMAGE_URL_PREFIX.length());
        if (strict && !mongoTemplate.exists(Query.query(Criteria.where("_id").is(imageId)), ProductImage.class)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "圖片不存在，請重新上傳。");
        }
        return normalized;
    }

    private void requireAuctionDescription(String desc) {
        if (desc == null || desc.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "競標商品必須填寫商品介紹。");
        }
    }

    private void notifyPriceDrop(Product before, Product after) {
        if (!"selling".equals(after.getStatus()) || before.getPrice() == null
                || after.getPrice() == null || after.getPrice() >= before.getPrice()) return;
        var recipients = ProductAudience.followers(mongoTemplate, after.getId());
        recipients.remove(after.getSellerId());
        if (recipients.isEmpty()) return;
        Instant now = Instant.now();
        String content = "「" + after.getName() + "」從 NT$ " + before.getPrice()
                + " 降至 NT$ " + after.getPrice() + "。";
        mongoTemplate.insert(recipients.stream().map(id -> new Notification(id,
                NotificationType.PRICE_DROP.name(), "追蹤商品降價", content, now,
                "PRODUCT", after.getId())).toList(), Notification.class);
        if (noticeStream != null) {
            TradingGuard.afterCommit(() -> recipients.forEach(noticeStream::auctionChanged));
        }
    }

    private void validateDirectPricing(Integer price, Integer quantity) {
        if (price == null || price < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "商品價格必須為 0 以上的整數。");
        }
        if (quantity == null || quantity < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "商品數量必須為 1 以上的整數。");
        }
    }

    private int validateAuctionFields(
            Integer startPrice, Integer bidIncrement, Instant endTime, Integer restrictedMinutes, boolean strict) {
        int minimum = strict ? 1 : 0;
        if (startPrice == null || startPrice < minimum) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "起標價必須為 " + minimum + " 以上的整數。");
        }
        if (bidIncrement == null || bidIncrement < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每標最低增額必須為 1 以上的整數。");
        }

        Instant now = Instant.now();
        if (endTime == null || !endTime.isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "結標時間必須晚於目前時間。");
        }

        int normalizedRestricted = restrictedMinutes == null ? (strict ? 30 : 0) : restrictedMinutes;
        if (normalizedRestricted < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "壓哨出價限制分鐘數不可小於 0。");
        }
        if (normalizedRestricted > 0) {
            Duration totalDuration = Duration.between(now, endTime);
            if (totalDuration.compareTo(Duration.ofMinutes(normalizedRestricted)) <= 0) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "壓哨出價限制時間不可大於或等於總競標時長。"
                );
            }
        }
        return normalizedRestricted;
    }

    private void broadcastDirectStockSafely(Product product) {
        try {
            directProductStreamService.broadcastStockUpdate(product);
        } catch (RuntimeException ex) {
            log.warn("更新直購商品成功但推播即時庫存失敗: productId={}", product.getId(), ex);
        }
    }

    private void broadcastDirectEndedSafely(Product product) {
        if (directProductStreamService == null) {
            return;
        }
        try {
            directProductStreamService.broadcastEnded(product);
        } catch (RuntimeException ex) {
            log.warn("下架直購商品成功但推播結束事件失敗: productId={}", product.getId(), ex);
        }
    }

    private void broadcastAuctionUpdatedSafely(Product product) {
        if (auctionStreamService == null) {
            return;
        }
        try {
            auctionStreamService.broadcastUpdated(product);
        } catch (RuntimeException ex) {
            log.warn("編輯競標商品成功但推播詳情更新失敗: productId={}", product.getId(), ex);
        }
    }

    private void broadcastCatalogUpsertSafely(Product product) {
        if (productCatalogStreamService == null) {
            return;
        }
        try {
            productCatalogStreamService.broadcastUpsert(product);
        } catch (RuntimeException ex) {
            log.warn("異動商品成功但推播公開列表更新失敗: productId={}", product.getId(), ex);
        }
    }

    private void broadcastCatalogRemoveSafely(Product product) {
        if (productCatalogStreamService == null) {
            return;
        }
        try {
            productCatalogStreamService.broadcastRemove(product);
        } catch (RuntimeException ex) {
            log.warn("下架商品成功但推播公開列表移除失敗: productId={}", product.getId(), ex);
        }
    }

    private void cleanupReplacedImage(String oldImage, String newImage) {
        if (newImage == null || oldImage == null || oldImage.isBlank() || oldImage.equals(newImage)) {
            return;
        }
        try {
            imageService.deleteIfUnused(oldImage);
        } catch (RuntimeException ex) {
            // 舊圖清理失敗不應影響已成功的商品編輯回應，後續會由定期排程回收
            log.warn("編輯商品後清理舊圖片失敗: {}", oldImage, ex);
        }
    }

    private void throwProductUpdateFailure(String productId, Long sellerId) {
        Product product = productRepository.findById(productId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到商品"));

        if (product.getSellerId() == null || !product.getSellerId().equals(sellerId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "你沒有權限修改這項商品");
        }
        if ("sold".equals(product.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已售出商品無法編輯");
        }
        if ("auction".equals(product.getType())) {
            if ("delisted".equals(product.getStatus())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "此競標商品目前遭停權暫停，無法編輯");
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "競標已結束或目前狀態不允許編輯");
        }
        if (!"direct".equals(product.getType())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "不支援編輯此商品類型");
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "商品目前的狀態不允許此操作");
    }

    private String normalize(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    private List<String> normalizeList(List<String> values) {
        if (values == null) {
            return List.of();
        }
        LinkedHashSet<String> cleaned = new LinkedHashSet<>();
        for (String value : values) {
            String item = normalize(value);
            if (item != null) {
                cleaned.add(item);
            }
        }
        return List.copyOf(cleaned);
    }
}
