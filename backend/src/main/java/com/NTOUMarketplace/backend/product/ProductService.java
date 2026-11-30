
package com.NTOUMarketplace.backend.product;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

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

    private static final Pattern PRODUCT_IMAGE_PATH = Pattern.compile("^/api/products/images/[A-Za-z0-9_-]+$");
    private final ProductRepository productRepository;
    private final ProductQueryRepository queryRepository;
    private final MongoTemplate mongoTemplate;

    public ProductService(
        ProductRepository productRepository,
        ProductQueryRepository queryRepository,
        MongoTemplate mongoTemplate) {

    this.productRepository = productRepository;
    this.queryRepository = queryRepository;
    this.mongoTemplate = mongoTemplate;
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

    public List<Product> getProductsBySellerId(Long sellerId) {
        return productRepository.findBySellerId(sellerId);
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
