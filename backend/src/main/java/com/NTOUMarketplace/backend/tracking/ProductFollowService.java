package com.NTOUMarketplace.backend.tracking;

import java.time.Instant;
import com.NTOUMarketplace.backend.product.AuctionArchive;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Criteria;
import java.util.List;
import java.util.HashMap;
import com.NTOUMarketplace.backend.product.ProductSummaryView;
import com.NTOUMarketplace.backend.product.ProductRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ProductFollowService {
    private final ProductFollowRepository follows;
    private final ProductRepository products;

    private final MongoTemplate db;

    @org.springframework.beans.factory.annotation.Autowired
    public ProductFollowService(ProductFollowRepository follows, ProductRepository products, MongoTemplate db) {
        this.db = db;
        this.follows = follows;
        this.products = products;
    }

    public ProductFollowService(ProductFollowRepository follows, ProductRepository products) {
        this(follows, products, null);
    }

    public record FollowItem(String productId, Instant createdAt, ProductSummaryView product, boolean held, String archiveId) {}

    public List<FollowItem> list(long memberId) {
        var records = follows.findByMemberIdOrderByCreatedAtDescIdDesc(memberId);
        if (records.isEmpty()) return List.of();

        var items = new HashMap<String, FollowItem>();
        var missing = new HashMap<String, ProductFollow>();
        for (var record : records) missing.put(record.productId(), record);
        for (var product : products.findAllById(new java.util.ArrayList<>(missing.keySet()))) {
            var record = missing.remove(product.getId());
            if (record != null) items.put(product.getId(), new FollowItem(product.getId(),
                    record.createdAt(), ProductSummaryView.from(product), product.isAuctionHold(), null));
        }
        if (db != null && !missing.isEmpty()) {
            var query = Query.query(Criteria.where("productId").in(missing.keySet()).and("deleted").is(true));
            for (var archive : db.find(query, AuctionArchive.class)) {
                var record = missing.get(archive.productId());
                if (record != null && archive.snapshot() != null) {
                    items.put(record.productId(), new FollowItem(record.productId(), record.createdAt(),
                            ProductSummaryView.from(archive.snapshot()), false, archive.id()));
                }
            }
        }
        return records.stream().map(record -> items.getOrDefault(record.productId(),
                new FollowItem(record.productId(), record.createdAt(), null, false, null))).toList();
    }

    public boolean isFollowing(long memberId, String productId) {
        requireProduct(productId);
        return follows.existsById(ProductFollow.key(memberId, productId));
    }

    public void follow(long memberId, String productId) {
        var product = products.findById(productId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "商品不存在。"));
        if ("delisted".equals(product.getStatus())) {
            if (follows.existsById(ProductFollow.key(memberId, productId))) return;
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "商品不存在。");
        }
        try {
            follows.insert(new ProductFollow(ProductFollow.key(memberId, productId),
                memberId, productId, Instant.now()));
        } catch (DuplicateKeyException alreadyFollowing) {
            // 重複點擊或並行請求維持同一筆關係，也不覆寫原始追蹤時間。
        }
    }

    public void unfollow(long memberId, String productId) {
        // 商品被刪除後仍可取消追蹤；也允許重複取消。
        follows.deleteById(ProductFollow.key(memberId, productId));
    }

    private void requireProduct(String productId) {
        if (!products.existsById(productId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "商品不存在。");
        }
    }
}
