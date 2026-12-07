
package com.NTOUMarketplace.backend.product;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@Service
public class ProductService {

    private static final Logger log = LoggerFactory.getLogger(ProductService.class);
    private static final Pattern PRODUCT_IMAGE_PATH = Pattern.compile("^/api/products/images/[A-Za-z0-9_-]+$");
    private final ProductRepository productRepository;
    private final ProductQueryRepository queryRepository;
    private final MongoTemplate mongoTemplate;
    private final ProductImageService imageService;

    public ProductService(
        ProductRepository productRepository,
        ProductQueryRepository queryRepository,
        MongoTemplate mongoTemplate,
        ProductImageService imageService) {

        this.productRepository = productRepository;
        this.queryRepository = queryRepository;
        this.mongoTemplate = mongoTemplate;
        this.imageService = imageService;
    }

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

        if (sellerId == null || sellerId <= 0) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }

        String normalizedType = normalize(type);
        if (!"direct".equals(normalizedType) && !"auction".equals(normalizedType)) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "商品類型必須為 direct 或 auction。"
            );
        }

        String normalizedName = normalize(name);
        if (normalizedName == null || normalizedName.length() > 100) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "商品名稱不可為空白，且長度不可超過 100 字。"
            );
        }

        String normalizedDesc = desc == null ? "" : desc.trim();
        if (normalizedDesc.length() > 2000) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "商品介紹不可超過 2000 字。"
            );
        }

        List<String> normalizedShipping = normalizeList(shipping);
        if (normalizedShipping.isEmpty()) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "請至少選擇一種運送方式。"
            );
        }

        List<String> normalizedTags = normalizeList(tags);
        if (normalizedTags.isEmpty()) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "請至少選擇一個商品標籤。"
            );
        }

        String normalizedImage = image == null ? "" : image.trim();
        if (!normalizedImage.isEmpty() && !PRODUCT_IMAGE_PATH.matcher(normalizedImage).matches()) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "商品圖片路徑格式不正確。"
            );
        }

        if ("direct".equals(normalizedType)) {
            if (price == null || price < 0) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "商品價格必須為 0 以上的整數。"
                );
            }

            if (quantity == null || quantity < 1) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "商品數量必須為 1 以上的整數。"
                );
            }

            return productRepository.insert(Product.createDirect(
                sellerId,
                normalizedName,
                normalizedDesc,
                normalizedShipping,
                normalizedImage,
                normalizedTags,
                price,
                quantity
            ));
        }

        // 競標模式驗證
        if (startPrice == null || startPrice < 0) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "起標價必須為 0 以上的整數。"
            );
        }

        if (bidIncrement == null || bidIncrement < 1) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "每標最低增額必須為 1 以上的整數。"
            );
        }

        Instant now = Instant.now();
        if (endTime == null || !endTime.isAfter(now)) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "結標時間必須晚於目前時間。"
            );
        }

        int normalizedRestricted = restrictedMinutes == null ? 0 : restrictedMinutes;
        if (normalizedRestricted < 0) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "壓哨出價限制分鐘數不可小於 0。"
            );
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

        return productRepository.insert(Product.createAuction(
            sellerId,
            normalizedName,
            normalizedDesc,
            normalizedShipping,
            normalizedImage,
            normalizedTags,
            startPrice,
            bidIncrement,
            endTime,
            normalizedRestricted
        ));
    }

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

        if (sellerId == null || sellerId <= 0) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }

        String normalizedId = normalize(productId);
        if (normalizedId == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到商品");
        }

        String normalizedName = normalize(name);
        if (normalizedName == null || normalizedName.length() > 100) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "商品名稱不可為空白，且長度不可超過 100 字。"
            );
        }

        String normalizedDesc = desc == null ? "" : desc.trim();
        if (normalizedDesc.length() > 2000) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "商品介紹不可超過 2000 字。"
            );
        }

        List<String> normalizedShipping = normalizeList(shipping);
        if (normalizedShipping.isEmpty()) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "請至少選擇一種運送方式。"
            );
        }

        List<String> normalizedTags = normalizeList(tags);
        if (normalizedTags.isEmpty()) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "請至少選擇一個商品標籤。"
            );
        }

        // image 為 null 代表本次未更換照片，保留原圖；非 null 時須符合圖片路徑格式或為空字串
        String normalizedImage = null;
        if (image != null) {
            normalizedImage = image.trim();
            if (!normalizedImage.isEmpty() && !PRODUCT_IMAGE_PATH.matcher(normalizedImage).matches()) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "商品圖片路徑格式不正確。"
                );
            }
        }

        if (price == null || price < 0) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "商品價格必須為 0 以上的整數。"
            );
        }

        if (quantity == null || quantity < 1) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "商品數量必須為 1 以上的整數。"
            );
        }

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
            if (normalizedImage != null) {
                String oldImage = beforeUpdate.getImage();
                if (oldImage != null && !oldImage.isBlank() && !oldImage.equals(normalizedImage)) {
                    try {
                        imageService.deleteIfUnused(oldImage);
                    } catch (RuntimeException ex) {
                        // 舊圖清理失敗不應影響已成功的商品編輯回應，後續會由定期排程回收
                        log.warn("編輯商品後清理舊圖片失敗: {}", oldImage, ex);
                    }
                }
            }
            return productRepository.findById(normalizedId)
                .orElseThrow(() -> new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "找不到商品"
                ));
        }

        // 更新未命中時進一步判斷原因並回傳對應狀態碼
        Product product = productRepository.findById(normalizedId)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "找不到商品"
            ));

        if (product.getSellerId() == null
                || !product.getSellerId().equals(sellerId)) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "你沒有權限修改這項商品"
            );
        }

        if (!"direct".equals(product.getType())) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "目前僅支援編輯直購商品"
            );
        }

        if ("sold".equals(product.getStatus())) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "已售出商品無法編輯"
            );
        }

        throw new ResponseStatusException(
            HttpStatus.CONFLICT,
            "商品目前的狀態不允許此操作"
        );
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
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "找不到商品"
            ));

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

        if (type != null
                && !type.equals("direct")
                && !type.equals("auction")) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "type 必須是 direct 或 auction"
            );
        }

        if (sort != null
                && !sort.equals("price_asc")
                && !sort.equals("price_desc")) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "sort 必須是 price_asc 或 price_desc"
            );
        }

        if ("delisted".equals(status)) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "已下架商品只能透過賣家商品管理 API 查詢"
            );
        }

        if (status != null
                && !status.equals("selling")
                && !status.equals("sold")) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "status 必須是 selling 或 sold"
            );
        }

        return queryRepository.search(keyword, type, tag, sort, status);
    }

    public Product changeStatus(
            String productId,
            Long sellerId,
            String expectedStatus,
            String newStatus) {

        // 只允許下架與重新上架兩種操作
        boolean delist = expectedStatus.equals("selling")
                && newStatus.equals("delisted");

        boolean relist = expectedStatus.equals("delisted")
                && newStatus.equals("selling");

        if (!delist && !relist) {
            throw new IllegalArgumentException("不允許的商品狀態轉換");
        }

        // 同時檢查商品 ID、賣家 ID、目前狀態
        Query query = Query.query(
            Criteria.where("_id").is(productId)
                .and("sellerId").is(sellerId)
                .and("status").is(expectedStatus)
        );

        Update update = new Update()
            .set("status", newStatus);

        // 條件符合才更新，並取得更新後的商品
        Product updated = mongoTemplate.findAndModify(
            query,
            update,
            FindAndModifyOptions.options().returnNew(true),
            Product.class
        );

        if (updated != null) {
            return updated;
        }

        // 更新失敗，進一步判斷原因
        Product product = productRepository.findById(productId)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "找不到商品"
            ));

        // 沒有 sellerId 的舊商品也不能任意操作
        if (product.getSellerId() == null
                || !product.getSellerId().equals(sellerId)) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "你沒有權限修改這項商品"
            );
        }

        // 商品存在、擁有者正確，但目前狀態不允許操作
        throw new ResponseStatusException(
            HttpStatus.CONFLICT,
            "商品目前的狀態不允許此操作"
        );
    }

    private String normalize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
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
