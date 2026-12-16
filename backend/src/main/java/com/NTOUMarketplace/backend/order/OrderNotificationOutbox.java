
package com.NTOUMarketplace.backend.order;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

// 訂單通知待處理事件
@Document(collection = "order_notification_outbox")
public class OrderNotificationOutbox {

    @Id
    private String id;

    private String orderId;
    private Long sellerId;

    private String productId;
    private String productName;
    private String orderSummary;

    void describeItems(java.util.List<OrderItem> items) {
        orderSummary = summarize(items);
    }

    public static String summarize(java.util.List<OrderItem> items) {
        OrderItem first = items.get(0);
        String summary = first.getName() + " ×" + first.getQuantity();
        if (items.size() > 1) {
            summary += "，另有 " + (items.size() - 1) + " 項商品";
        }
        return summary;
    }

    public String getOrderSummary() {
        return orderSummary;
    }

    // pending：等待派送或重試
    // processing：正在處理
    // sent：通知已成功
    // failed：已達最大嘗試次數，停止自動重試
    private String status;

    private int attempts;
    private String lastError;

    private Instant createdAt;
    private Instant sentAt;

    // 目前持有處理權的 Token
    private String claimToken;

    // 處理權到期時間
    private Instant leaseUntil;

    // 新增：下一次允許重試的時間
    private Instant nextRetryAt;

    // 供 MongoDB 讀取資料使用
    public OrderNotificationOutbox() {
    }

    // 建立新的待通知事件
    public static OrderNotificationOutbox create(
            String orderId,
            Long sellerId,
            String productId,
            String productName) {

        if (orderId == null || orderId.isBlank()) {
            throw new IllegalArgumentException(
                    "訂單 ID 不可為空");
        }

        if (sellerId == null || sellerId <= 0) {
            throw new IllegalArgumentException(
                    "賣家 ID 不正確");
        }

        if (productId == null || productId.isBlank()) {
            throw new IllegalArgumentException(
                    "商品 ID 不可為空");
        }

        if (productName == null || productName.isBlank()) {
            throw new IllegalArgumentException(
                    "商品名稱不可為空");
        }

        OrderNotificationOutbox event =
                new OrderNotificationOutbox();

        event.id = orderId;
        event.orderId = orderId;
        event.sellerId = sellerId;

        event.productId = productId;
        event.productName = productName;

        event.status = "pending";
        event.attempts = 0;
        event.lastError = null;

        event.createdAt = Instant.now();
        event.sentAt = null;

        event.claimToken = null;
        event.leaseUntil = null;

        // 新通知可以立即進入第一次派送
        event.nextRetryAt = null;

        return event;
    }

    // 原有方法：將通知標記為成功
    public void markSent() {

        if ("sent".equals(this.status)) {
            throw new IllegalStateException(
                    "此通知事件已經完成");
        }

        if ("failed".equals(this.status)) {
            throw new IllegalStateException(
                    "已停止的通知不能直接標記成功");
        }

        this.status = "sent";
        this.attempts++;
        this.lastError = null;
        this.sentAt = Instant.now();

        this.claimToken = null;
        this.leaseUntil = null;
        this.nextRetryAt = null;
    }

    // 原有方法：記錄通知失敗
    // 保留給既有單元測試與非交易物件操作
    public void markFailed(String error) {

        if ("sent".equals(this.status)
                || "failed".equals(this.status)) {
            throw new IllegalStateException(
                    "已結束的通知不可再次標記失敗");
        }

        this.status = "pending";
        this.attempts++;
        this.lastError = normalizeError(error);

        this.claimToken = null;
        this.leaseUntil = null;
        this.nextRetryAt = null;
    }

    // 新增：記錄失敗並安排下一次重試
    public void scheduleRetry(
            String error,
            Instant nextRetryAt) {

        if ("sent".equals(this.status)
                || "failed".equals(this.status)) {
            throw new IllegalStateException(
                    "已結束的通知不可安排重試");
        }

        if (nextRetryAt == null) {
            throw new IllegalArgumentException(
                    "下一次重試時間不可為空");
        }

        this.status = "pending";
        this.lastError = normalizeError(error);
        this.nextRetryAt = nextRetryAt;

        this.claimToken = null;
        this.leaseUntil = null;

        // 不在這裡增加 attempts
        // 後續將由 MongoDB 原子領取操作負責計數
    }

    // 新增：達到最大嘗試次數，停止自動重試
    public void markPermanentlyFailed(String error) {

        if ("sent".equals(this.status)) {
            throw new IllegalStateException(
                    "已成功的通知不可標記為失敗");
        }

        this.status = "failed";
        this.lastError = normalizeError(error);
        this.nextRetryAt = null;

        this.claimToken = null;
        this.leaseUntil = null;
    }

    // 新增：檢查通知是否已到允許重試的時間
    public boolean isRetryDue(Instant now) {

        if (now == null) {
            throw new IllegalArgumentException(
                    "目前時間不可為空");
        }

        if (!"pending".equals(this.status)) {
            return false;
        }

        return nextRetryAt == null
                || !now.isBefore(nextRetryAt);
    }

    // 統一處理錯誤訊息
    private String normalizeError(String error) {

        String message = error == null || error.isBlank()
                ? "未知通知錯誤"
                : error;

        return message.length() > 200
                ? message.substring(0, 200)
                : message;
    }

    public String getId() {
        return id;
    }

    public String getOrderId() {
        return orderId;
    }

    public Long getSellerId() {
        return sellerId;
    }

    public String getProductId() {
        return productId;
    }

    public String getProductName() {
        return productName;
    }

    public String getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public String getLastError() {
        return lastError;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getSentAt() {
        return sentAt;
    }

    public String getClaimToken() {
        return claimToken;
    }

    public Instant getLeaseUntil() {
        return leaseUntil;
    }

    public Instant getNextRetryAt() {
        return nextRetryAt;
    }
}
