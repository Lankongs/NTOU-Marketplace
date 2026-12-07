
package com.NTOUMarketplace.backend.order;

import java.time.Instant;
import java.util.List;

import com.NTOUMarketplace.backend.product.Product;

import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderCancellationService {

    private final MongoTemplate mongoTemplate;

    public OrderCancellationService(
            MongoTemplate mongoTemplate) {

        this.mongoTemplate = mongoTemplate;
    }

    // ==========================================
    // 買家取消訂單，並恢復商品庫存
    // ==========================================

    @Transactional(
            transactionManager = "mongoTransactionManager"
    )
    public Order cancelOrder(
            String orderId,
            Long buyerId,
            String reason) {

        // 第一步：檢查基本參數
        if (orderId == null || orderId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "訂單 ID 不可為空");
        }

        if (buyerId == null || buyerId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "會員身分不正確");
        }

        if (reason == null
                || reason.isBlank()
                || reason.length() > 200) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "取消原因必須為 1 至 200 個字元");
        }

        String cancelReason = reason.strip();

        // 第二步：只查詢目前買家自己的訂單
        Query orderQuery = Query.query(
                Criteria.where("_id").is(orderId)
                        .and("buyerId").is(buyerId)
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

        // 第三步：檢查是否符合取消條件
        if (!"processing".equals(order.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "目前訂單狀態不允許取消");
        }

        if (!"pending".equals(
                order.getPaymentStatus())) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "已付款的訂單不能直接取消");
        }

        if (!"pending".equals(
                order.getShipmentStatus())) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "已出貨的訂單不能直接取消");
        }

        // 庫存必須確實扣除過，且尚未恢復
        if (!order.isInventoryAdjusted()
                || order.isInventoryRestored()) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "訂單庫存狀態不正確，無法取消");
        }

        List<OrderItem> items = order.getItems();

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

        // 第四步：用條件式更新取得取消資格
        // 避免兩個請求同時成功取消同一張訂單
        Query cancelQuery = Query.query(
                Criteria.where("_id").is(orderId)
                        .and("buyerId").is(buyerId)
                        .and("status").is("processing")
                        .and("paymentStatus").is("pending")
                        .and("shipmentStatus").is("pending")
                        .and("inventoryAdjusted").is(true)
                        .and("inventoryRestored").is(false)
        );

        Update cancelUpdate = new Update()
                .set("status", "cancelled")
                .set("cancelStatus", "cancelled")
                .set("cancelledAt", Instant.now())
                .set("requestedBy", buyerId)
                .set("cancelReason", cancelReason)
                .set("inventoryRestored", true);

        Order cancelledOrder =
                mongoTemplate.findAndModify(
                        cancelQuery,
                        cancelUpdate,
                        FindAndModifyOptions.options()
                                .returnNew(true),
                        Order.class
                );

        if (cancelledOrder == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "訂單狀態已改變，請重新整理");
        }

        // 第五步：逐項恢復商品庫存
        for (OrderItem item : items) {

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
                        "商品庫存恢復失敗，取消訂單已回滾");
            }
        }

        // 第六步：全部完成才結束 Transaction
        return cancelledOrder;
    }
}
