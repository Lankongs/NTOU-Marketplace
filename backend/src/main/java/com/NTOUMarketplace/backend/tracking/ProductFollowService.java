package com.NTOUMarketplace.backend.tracking;

import java.time.Instant;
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

    public ProductFollowService(ProductFollowRepository follows, ProductRepository products) {
        this.follows = follows;
        this.products = products;
    }

    public record FollowItem(String productId, Instant createdAt, ProductSummaryView product) {}

    public List<FollowItem> list(long memberId) {
        var records = follows.findByMemberIdOrderByCreatedAtDescIdDesc(memberId);
        if (records.isEmpty()) return List.of();

        // 一次取得商品，再依追蹤順序組合。下架或已刪除的商品只保留取消入口。
        var visible = new HashMap<String, ProductSummaryView>();
        for (var product : products.findAllById(records.stream().map(ProductFollow::productId).toList())) {
            if (!"delisted".equals(product.getStatus())) {
                visible.put(product.getId(), ProductSummaryView.from(product));
            }
        }
        return records.stream().map(record -> new FollowItem(record.productId(),
            record.createdAt(), visible.get(record.productId()))).toList();
    }

    public boolean isFollowing(long memberId, String productId) {
        requireProduct(productId);
        return follows.existsById(ProductFollow.key(memberId, productId));
    }

    public void follow(long memberId, String productId) {
        requireProduct(productId);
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
