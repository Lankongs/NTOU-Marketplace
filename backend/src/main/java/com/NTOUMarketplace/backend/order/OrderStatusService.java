
package com.NTOUMarketplace.backend.order;

import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import com.NTOUMarketplace.backend.notification.Notification;

import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderStatusService {

    private final MongoTemplate mongoTemplate;
    private OrderStatusNotifications updates;

    @Autowired
    void setUpdates(OrderStatusNotifications updates) {
        this.updates = updates;
    }

    public OrderStatusService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    // ==========================================
    // 賣家確認收到款項
    // paymentStatus: pending -> paid
    // ==========================================

    @Transactional(transactionManager = "mongoTransactionManager")
    public Order confirmPayment(
            String orderId,
            Long sellerId) {

        validateInput(orderId, sellerId);

        // 先確認操作的人是不是這張訂單的賣家
        ensureVisibleToMember(orderId, "sellerId", sellerId);

        // 只有未付款、未出貨、處理中的訂單可以確認收款
        Query query = Query.query(
                Criteria.where("_id").is(orderId)
                        .and("sellerId").is(sellerId)
                        .and("status").is("processing")
                        .and("cancelStatus").in(null, "none", "rejected")
                        .and("paymentStatus").is("pending")
                        .and("shipmentStatus").is("pending")
                        .and("inventoryAdjusted").is(true)
                        .and("inventoryRestored").is(false)
        );

        Update update = new Update()
                .set("paymentStatus", "paid")
                .set("confirmedAt", Instant.now());

        Order updated = updateOrder(query, update);
        if (updates != null) updates.changed(updated, sellerId, "賣家已確認收款");
        return updated;
    }

    // ==========================================
    // 賣家確認出貨或面交交付
    // shipmentStatus: pending -> shipped
    // ==========================================

    @Transactional(transactionManager = "mongoTransactionManager")
    public Order shipOrder(
            String orderId,
            Long sellerId,
            String trackingNumber) {

        validateInput(orderId, sellerId);

        Order order = findMemberOrder(
                orderId,
                "sellerId",
                sellerId
        );

        // 面交不一定有物流追蹤碼
        boolean isMeetup =
                "meet".equals(order.getShippingCode());

        String tracking = trackingNumber == null
                ? ""
                : trackingNumber.strip();

        if (tracking.length() > 100) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "物流追蹤碼不可超過 100 個字元");
        }

        // 非面交訂單必須提供物流追蹤碼
        if (!isMeetup && tracking.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "請提供物流追蹤碼");
        }

        // 必須先確認收款，才能出貨
        Query query = Query.query(
                Criteria.where("_id").is(orderId)
                        .and("sellerId").is(sellerId)
                        .and("status").is("processing")
                        .and("cancelStatus").in(null, "none", "rejected")
                        .and("paymentStatus").is("paid")
                        .and("shipmentStatus").is("pending")
                        .and("inventoryAdjusted").is(true)
                        .and("inventoryRestored").is(false)
        );

        Update update = new Update()
                .set("shipmentStatus", "shipped")
                .set("shippedAt", Instant.now());

        // 面交且沒有追蹤碼時，不儲存空字串
        if (!tracking.isBlank()) {
            update.set("tracingNumber", tracking);
        }

        Order updated = updateOrder(query, update);
        if (updates != null) updates.changed(updated, sellerId, isMeetup ? "賣家已交付商品" : "賣家已出貨");
        return updated;
    }

    // ==========================================
    // 買家確認完成交易
    // status: processing -> completed
    // ==========================================

    public Order completeOrder(
            String orderId,
            Long buyerId) {

        validateInput(orderId, buyerId);

        // 只有買家本人可以確認完成
        ensureVisibleToMember(orderId, "buyerId", buyerId);

        // 必須已付款且已出貨
        Query query = Query.query(
                Criteria.where("_id").is(orderId)
                        .and("buyerId").is(buyerId)
                        .and("status").is("processing")
                        .and("cancelStatus").in(null, "none", "rejected")
                        .and("paymentStatus").is("paid")
                        .and("shipmentStatus").is("shipped")
                        .and("inventoryAdjusted").is(true)
                        .and("inventoryRestored").is(false)
        );

        Update update = new Update()
                .set("status", "completed")
                .set("completedAt", Instant.now());

        Order completed = updateOrder(query, update);
        // 只在狀態成功轉換後通知，個別通知失敗不影響已完成的訂單。
        for (Long member : new Long[]{completed.getBuyerId(), completed.getSellerId()}) {
            if (member == null) continue;
            try {
                mongoTemplate.insert(new Notification("review-open:" + orderId + ":" + member,
                        member, "REVIEW_OPEN", "交易已完成", "歡迎在訂單完成後 30 天內留下評價。",
                        Instant.now(), "REVIEW", "pending"));
            } catch (RuntimeException ex) {
                org.slf4j.LoggerFactory.getLogger(OrderStatusService.class).warn("評價提醒發送失敗", ex);
            }
        }
        // 完成交易沿用雙方既有的評價提醒。
        if (updates != null) updates.refresh(completed);
        return completed;
    }

    // ==========================================
    // 共用方法：檢查基本參數
    // ==========================================

    private void validateInput(
            String orderId,
            Long memberId) {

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
    }

    // ==========================================
    // 共用方法：確認會員擁有這張訂單的操作權限
    // ==========================================

    private void ensureVisibleToMember(
            String orderId,
            String memberField,
            Long memberId) {

        findMemberOrder(orderId, memberField, memberId);
    }

    private Order findMemberOrder(
            String orderId,
            String memberField,
            Long memberId) {

        // memberField 只能由本類別內部傳入
        if (!"buyerId".equals(memberField)
                && !"sellerId".equals(memberField)) {
            throw new IllegalArgumentException(
                    "不支援的會員欄位");
        }

        Query query = Query.query(
                Criteria.where("_id").is(orderId)
                        .and(memberField).is(memberId)
        );

        Order order = mongoTemplate.findOne(
                query,
                Order.class
        );

        if (order == null) {
            // 不透露訂單是否存在
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "找不到訂單");
        }

        return order;
    }

    // ==========================================
    // 共用方法：條件式更新訂單
    // ==========================================

    private Order updateOrder(
            Query query,
            Update update) {

        Order updatedOrder =
                mongoTemplate.findAndModify(
                        query,
                        update,
                        FindAndModifyOptions.options()
                                .returnNew(true),
                        Order.class
                );

        if (updatedOrder == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "目前訂單狀態不允許此操作，請重新整理");
        }

        return updatedOrder;
    }
}
