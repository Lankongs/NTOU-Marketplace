
package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.moderation.TradingGuard;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.NTOUMarketplace.backend.product.DirectProductStreamService;
import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.product.ProductCatalogStreamService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderCancellationService {

    private static final Logger log = LoggerFactory.getLogger(OrderCancellationService.class);

    private final MongoTemplate mongoTemplate;
    private OrderStatusNotifications updates;

    @Autowired
    void setUpdates(OrderStatusNotifications updates) {
        this.updates = updates;
    }
    private final DirectProductStreamService directProductStreamService;
    private final ProductCatalogStreamService productCatalogStreamService;

    public OrderCancellationService(
            MongoTemplate mongoTemplate) {
        this(mongoTemplate, null, null);
    }

    public OrderCancellationService(
            MongoTemplate mongoTemplate,
            DirectProductStreamService directProductStreamService) {
        this(mongoTemplate, directProductStreamService, null);
    }

    @Autowired
    public OrderCancellationService(
            MongoTemplate mongoTemplate,
            DirectProductStreamService directProductStreamService,
            ProductCatalogStreamService productCatalogStreamService) {

        this.mongoTemplate = mongoTemplate;
        this.directProductStreamService = directProductStreamService;
        this.productCatalogStreamService = productCatalogStreamService;
    }
    
    // ==========================================
    // 買家或賣家提出取消訂單申請
    // 申請時不取消訂單，也不恢復庫存
    // ==========================================
    @Transactional(
            transactionManager = "mongoTransactionManager"
    )
    public Order cancelOrder(
            String orderId,
            Long memberId,
            String reason) {

        // 第一步：驗證訂單 ID 與會員 ID
        if (orderId == null || orderId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "訂單 ID 不可為空");
        }

        if (memberId == null || memberId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "會員身分不正確");
        }

        // 第二步：驗證取消原因
        String cancelReason = reason == null
                ? ""
                : reason.strip();

        if (cancelReason.isBlank()
                || cancelReason.length() > 200) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "取消原因必須為 1 至 200 個字元");
        }

        // 第三步：確認操作者是買家或賣家
        Query orderQuery = Query.query(
                Criteria.where("_id").is(orderId)
                        .orOperator(
                                Criteria.where("buyerId").is(memberId),
                                Criteria.where("sellerId").is(memberId)
                        )
        );

        Order order = mongoTemplate.findOne(
                orderQuery,
                Order.class
        );

        if (order == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "找不到訂單");
        }

        // 第四步：只有處理中、尚未付款、尚未交付的訂單可以申請取消
        if (!"processing".equals(order.getStatus())
                || !"pending".equals(order.getPaymentStatus())
                || !"pending".equals(order.getShipmentStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "只有尚未付款、尚未交付的訂單可以申請取消");
        }


        // 第五步：每張訂單只能提出一次取消申請
        String cancelStatus = order.getCancelStatus();

        if (cancelStatus != null
                && !cancelStatus.isBlank()
                && !"none".equals(cancelStatus)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "每張訂單只能申請取消一次");
        }

        if (!order.isInventoryAdjusted()
                || order.isInventoryRestored()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "訂單庫存狀態不正確");
        }

        // 第六步：用條件式更新防止重複申請
        Query requestQuery = Query.query(
                Criteria.where("_id").is(orderId)
                        .and("status").is("processing")
                        .and("shipmentStatus").is("pending")
                        .and("paymentStatus").is("pending")
                        .and("inventoryAdjusted").is(true)
                        .and("inventoryRestored").is(false)
                        .and("cancelStatus").in(null, "none")
                        .orOperator(
                                Criteria.where("buyerId").is(memberId),
                                Criteria.where("sellerId").is(memberId)
                        )
        );

        Update requestUpdate = new Update()
                .set("cancelStatus", "pending")
                .set("requestedBy", memberId)
                .set("cancelReason", cancelReason)
                .set("cancelRequestedAt", Instant.now());

        Order updatedOrder = mongoTemplate.findAndModify(
                requestQuery,
                requestUpdate,
                FindAndModifyOptions.options().returnNew(true),
                Order.class
        );

        if (updatedOrder == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "取消申請狀態已改變，請重新整理");
        }

        // 此階段不恢復庫存，等待另一方同意
        if (updates != null) updates.changed(updatedOrder, memberId, "對方申請取消訂單");
        return updatedOrder;
    }


    // ==========================================
    // 由另一方同意或拒絕取消申請
    // approve：取消訂單並恢復庫存
    // reject：拒絕申請，讓交易繼續
    // ==========================================
    @Transactional(
            transactionManager = "mongoTransactionManager"
    )
    public Order respondCancellation(
            String orderId,
            Long memberId,
            String decision) {

        // 第一步：檢查基本參數
        if (orderId == null || orderId.isBlank()
                || memberId == null || memberId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "訂單或會員資料不正確");
        }

        if (!"approve".equals(decision)
                && !"reject".equals(decision)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "只能選擇同意或拒絕");
        }

        // 第二步：只有買賣雙方可以查看這張訂單
        Query orderQuery = Query.query(
                Criteria.where("_id").is(orderId)
                        .orOperator(
                                Criteria.where("buyerId").is(memberId),
                                Criteria.where("sellerId").is(memberId)
                        )
        );

        Order order = mongoTemplate.findOne(
                orderQuery, Order.class);

        if (order == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "找不到訂單");
        }

        // 第三步：檢查是否有待回覆的申請
        if (!"processing".equals(order.getStatus())
                || !"pending".equals(order.getCancelStatus())
                || !"pending".equals(order.getShipmentStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "目前沒有可以回覆的取消申請");
        }

        // 已確認付款時不得批准或處理一般取消申請
        if (!"pending".equals(order.getPaymentStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "訂單已確認付款，不能使用一般取消流程");
        }

        // 第四步：申請者不可自己同意或拒絕
        Long requester = order.getRequestedBy();

        if (requester == null
                || (!requester.equals(order.getBuyerId())
                    && !requester.equals(order.getSellerId()))
                || requester.equals(memberId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "只能由另一方回覆取消申請");
        }

        // 確認回覆者確實是另一位交易當事人
        Long responder = requester.equals(order.getBuyerId())
                ? order.getSellerId()
                : order.getBuyerId();

        if (!memberId.equals(responder)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "無權回覆取消申請");
        }

        if (!order.isInventoryAdjusted()
                || order.isInventoryRestored()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "訂單庫存狀態不正確");
        }

        boolean approved = "approve".equals(decision);
        List<OrderItem> items = order.getItems();

        // 同意取消時，先檢查商品資料
        if (approved) {
            if (items == null || items.isEmpty()) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "訂單沒有商品資料");
            }

            for (OrderItem item : items) {
                if (item == null
                        || item.getProductId() == null
                        || item.getProductId().isBlank()
                        || item.getQuantity() == null
                        || item.getQuantity() <= 0) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "訂單商品資料不正確");
                }
            }
        }

        // 第五步：使用條件式更新，避免重複回覆
        Query respondQuery = Query.query(
                Criteria.where("_id").is(orderId)
                        .and("status").is("processing")
                        .and("cancelStatus").is("pending")
                        .and("requestedBy").is(requester)
                        .and("shipmentStatus").is("pending")
                        .and("paymentStatus").is("pending")
                        .and("inventoryAdjusted").is(true)
                        .and("inventoryRestored").is(false)
                        .orOperator(
                                Criteria.where("buyerId").is(memberId),
                                Criteria.where("sellerId").is(memberId)
                        )
        );

        Instant now = Instant.now();

        Update respondUpdate = new Update()
                .set("cancelStatus",
                        approved ? "approved" : "rejected")
                .set("cancelRespondedAt", now)
                .set("cancelRespondedBy", memberId);

        // 同意時才將訂單正式取消
        if (approved) {
            respondUpdate
                    .set("status", "cancelled")
                    .set("cancelledAt", now)
                    .set("inventoryRestored", true);
        }

        Order updatedOrder = mongoTemplate.findAndModify(
                respondQuery,
                respondUpdate,
                FindAndModifyOptions.options().returnNew(true),
                Order.class
        );

        if (updatedOrder == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "取消申請狀態已改變，請重新整理");
        }

        Map<String, Product> restoredProductsById = new LinkedHashMap<>();
        // 第六步：只有同意取消才恢復商品庫存
        // 得標訂單取消後保留已使用的資格，不回補競標庫存。
        if (approved && order.getAuctionAwardId() == null) {
            TradingGuard.touch(mongoTemplate, order.getSellerId());
            boolean suspended = TradingGuard.suspended(mongoTemplate, order.getSellerId());
            for (OrderItem item : items) {
                if (item.isAuction()) continue; // 結標後取消不會重新開標
                Query productQuery = Query.query(
                        Criteria.where("_id")
                                .is(item.getProductId())
                                .and("sellerId")
                                .is(order.getSellerId())
                                .and("type")
                                .is("direct")
                );

                Update restoreUpdate = new Update()
                        .inc("quantity", item.getQuantity());

                var result = mongoTemplate.updateFirst(
                        productQuery,
                        restoreUpdate,
                        Product.class
                );

                if (result.getModifiedCount() != 1) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "庫存恢復失敗，取消操作將回滾");
                }

                // 若商品原本因售完而為 sold，恢復庫存後自動轉回 selling（不影響賣家手動下架的 delisted）
                Query relistIfSoldQuery = Query.query(
                        Criteria.where("_id")
                                .is(item.getProductId())
                                .and("sellerId")
                                .is(order.getSellerId())
                                .and("type")
                                .is("direct")
                                .and("status")
                                .is("sold")
                                .and("quantity")
                                .gt(0)
                );
                mongoTemplate.updateFirst(
                        relistIfSoldQuery,
                        new Update().set("status", suspended ? "delisted" : "selling"),
                        Product.class
                );

                Product latestProduct = mongoTemplate.findById(item.getProductId(), Product.class);
                if (latestProduct != null && latestProduct.getId() != null) {
                    restoredProductsById.put(latestProduct.getId(), latestProduct);
                }
            }
        }

        scheduleStockBroadcastAfterCommit(List.copyOf(restoredProductsById.values()));

        // Transaction 成功後才保留更新結果
        if (updates != null) {
            updates.changed(updatedOrder, memberId, approved ? "對方已同意取消訂單" : "對方已拒絕取消訂單");
        }
        return updatedOrder;
    }

    private void scheduleStockBroadcastAfterCommit(List<Product> products) {
        if ((directProductStreamService == null && productCatalogStreamService == null) || products.isEmpty()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    broadcastStockUpdatesSafely(products);
                }
            });
            return;
        }
        broadcastStockUpdatesSafely(products);
    }

    private void broadcastStockUpdatesSafely(List<Product> products) {
        for (Product product : products) {
            if (directProductStreamService != null) {
                try {
                    directProductStreamService.broadcastStockUpdate(product);
                } catch (RuntimeException ex) {
                    log.warn("取消訂單恢復庫存成功但推播直購商品失敗: productId={}", product.getId(), ex);
                }
            }
            if (productCatalogStreamService != null) {
                try {
                    if ("delisted".equals(product.getStatus())) {
                        productCatalogStreamService.broadcastRemove(product);
                    } else {
                        productCatalogStreamService.broadcastUpsert(product);
                    }
                } catch (RuntimeException ex) {
                    log.warn("取消訂單恢復庫存成功但推播公開列表更新失敗: productId={}", product.getId(), ex);
                }
            }
        }
    }


}
