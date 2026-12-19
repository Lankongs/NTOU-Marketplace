package com.NTOUMarketplace.backend.product;

import com.NTOUMarketplace.backend.order.Order;
import java.util.Objects;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

/**
 * 處理商品刪除：僅允許賣家刪除已下架或已售出、且無未完成訂單與未結帳得標的商品，
 * 並在交易提交後透過 SSE 通知首頁與商品頁即時移除。
 */
@Service
public class ProductDeletionService {

    private final MongoTemplate mongoTemplate;
    private final ProductCatalogStreamService productCatalogStreamService;
    private final DirectProductStreamService directProductStreamService;
    private final AuctionStreamService auctionStreamService;

    public ProductDeletionService(
            MongoTemplate mongoTemplate,
            ProductCatalogStreamService productCatalogStreamService,
            DirectProductStreamService directProductStreamService,
            AuctionStreamService auctionStreamService) {
        this.mongoTemplate = mongoTemplate;
        this.productCatalogStreamService = productCatalogStreamService;
        this.directProductStreamService = directProductStreamService;
        this.auctionStreamService = auctionStreamService;
    }

    @Transactional(transactionManager = "mongoTransactionManager")
    public void deleteProduct(String productId, Long sellerId) {
        if (productId == null || productId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少商品 ID。");
        }
        if (sellerId == null || sellerId <= 0) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }

        String trimmedId = productId.trim();
        Product product = mongoTemplate.findById(trimmedId, Product.class);
        if (product == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到指定的商品。");
        }
        if (!Objects.equals(product.getSellerId(), sellerId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "您無權刪除此商品。");
        }
        if (product.isAuctionHold()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "競標暫停中，須待管理員處理後才能刪除。");
        }
        if (!isDeletable(product)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "販售中的商品不可刪除，請先下架。");
        }

        boolean hasActiveOrders = mongoTemplate.exists(
            Query.query(Criteria.where("items.productId").is(product.getId())
                .and("status").nin("completed", "cancelled")),
            Order.class
        );
        if (hasActiveOrders) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "此商品尚有未完成訂單，無法刪除。");
        }

        boolean hasPendingAward = !product.isAuctionOrdered()
            && !mongoTemplate.exists(
                Query.query(Criteria.where("items.productId").is(product.getId())),
                Order.class
            )
            && mongoTemplate.exists(
                Query.query(Criteria.where("_id").is(product.getId()).and("orderId").is(null)),
                AuctionAward.class
            );
        if (hasPendingAward) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "此競標商品尚有得標者未完成下單，無法刪除。");
        }

        Query deleteQuery = Query.query(
            Criteria.where("_id").is(product.getId())
                .and("sellerId").is(sellerId)
                .and("auctionHold").ne(true)
                .orOperator(
                    Criteria.where("status").in("delisted", "sold"),
                    Criteria.where("type").is("direct").and("quantity").lte(0)
                )
        );
        Product deleted = mongoTemplate.findAndRemove(deleteQuery, Product.class);
        if (deleted == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "商品狀態已變動，無法刪除。");
        }

        AuctionArchive.preserve(mongoTemplate, deleted, true);
        scheduleBroadcastAfterCommit(deleted);
    }

    private boolean isDeletable(Product product) {
        String status = product.getStatus();
        if ("delisted".equals(status) || "sold".equals(status)) {
            return true;
        }
        return "direct".equals(product.getType())
            && product.getQuantity() != null
            && product.getQuantity() <= 0;
    }

    private void scheduleBroadcastAfterCommit(Product deleted) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    broadcastDeletion(deleted);
                }
            });
            return;
        }
        broadcastDeletion(deleted);
    }

    private void broadcastDeletion(Product deleted) {
        productCatalogStreamService.broadcastRemove(deleted);
        if ("direct".equals(deleted.getType())) {
            directProductStreamService.broadcastEnded(deleted);
        } else if ("auction".equals(deleted.getType())) {
            auctionStreamService.broadcastEnded(deleted);
        }
    }
}
