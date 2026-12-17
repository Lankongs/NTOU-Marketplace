
package com.NTOUMarketplace.backend.order;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

// MongoDB 中的一筆訂單
// 一張訂單只對應一位買家與一位賣家
@Document(collection = "orders")
public class Order {

    @Id
    private String id;
    private String auctionAwardId;

    public String getAuctionAwardId() { return auctionAwardId; }
    void linkAward(String awardId) { this.auctionAwardId = awardId; }

    // 買家與賣家資訊
    private Long buyerId;
    private Long sellerId;
    private String buyerName;
    private String sellerName;

    // 訂單建立時間及商品快照
    private Instant createdAt;
    private List<OrderItem> items;

    // 配送資訊
    private String shippingCode;
    private String shippingMethod;
    private Map<String, String> shippingInfo;
    private Integer shippingFee;

    // 訂單金額
    private Integer subtotal;
    private Integer totalAmount;

    // 付款資訊
    private String paymentMethod;
    private String paymentStatus;
    private Instant confirmedAt;

    // 出貨資訊
    private String shipmentStatus;
    private String tracingNumber;
    private Instant shippedAt;
    private Instant arrivalNotifiedAt;
    private Instant autoCompleteAt;
    private Instant receiptPausedAt;
    private boolean receiptBlocked;
    private boolean completedAutomatically;
    public boolean isCompletedAutomatically() { return completedAutomatically; }

    public Instant getArrivalNotifiedAt() { return arrivalNotifiedAt; }
    public Instant getAutoCompleteAt() { return autoCompleteAt; }
    public Instant getReceiptPausedAt() { return receiptPausedAt; }
    public boolean isReceiptBlocked() { return receiptBlocked; }

    // 訂單狀態
    private String status = "processing";
    private Instant completedAt;
    private Instant cancelledAt;

    // 取消訂單資訊
    private String cancelStatus;
    private Long requestedBy;
    private String cancelReason;

    // 提出取消申請的時間
    private Instant cancelRequestedAt;

    // 回覆取消申請的時間
    private Instant cancelRespondedAt;

    // 回覆取消申請的會員 ID
    private Long cancelRespondedBy;

    // 紀錄庫存調整狀態
    private boolean inventoryAdjusted;
    private boolean inventoryRestored;

    // MongoDB 讀取訂單時使用
    public Order() {
    }

    // 建立一筆待處理訂單
    // 注意：本方法只建立 Java 物件，不會寫入資料庫
    public static Order createProcessing(
            Long buyerId,
            Long sellerId,
            String buyerName,
            String sellerName,
            List<OrderItem> items,
            String shippingCode,
            Map<String, String> shippingInfo,
            int shippingFee,
            int subtotal,
            int totalAmount) {

        // 檢查買家與賣家
        if (buyerId == null || buyerId <= 0
                || sellerId == null || sellerId <= 0) {
            throw new IllegalArgumentException(
                    "買家或賣家 ID 不正確");
        }

        if (buyerId.equals(sellerId)) {
            throw new IllegalArgumentException(
                    "不能購買自己的商品");
        }

        // 訂單不能沒有商品
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException(
                    "訂單商品不可為空");
        }

        // 確認商品快照中的價格與數量有效
        int calculatedSubtotal = 0;

        try {
            for (OrderItem item : items) {

                if (item == null
                        || item.getProductId() == null
                        || item.getProductId().isBlank()
                        || item.getUnitPrice() == null
                        || item.getUnitPrice() < 0
                        || item.getQuantity() == null
                        || item.getQuantity() <= 0) {

                    throw new IllegalArgumentException(
                            "訂單商品資料不正確");
                }

                int itemTotal = Math.multiplyExact(
                        item.getUnitPrice(),
                        item.getQuantity()
                );

                calculatedSubtotal = Math.addExact(
                        calculatedSubtotal,
                        itemTotal
                );
            }
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException(
                    "商品金額超出允許範圍", ex);
        }

        if (shippingCode == null
                || !List.of("meet", "seven", "family", "post")
                        .contains(shippingCode)) {
            throw new IllegalArgumentException(
                    "配送方式不正確");
        }

        if (shippingFee < 0
                || calculatedSubtotal != subtotal) {
            throw new IllegalArgumentException(
                    "訂單金額不正確");
        }

        try {
            if (Math.addExact(subtotal, shippingFee)
                    != totalAmount) {
                throw new IllegalArgumentException(
                        "訂單總金額不正確");
            }
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException(
                    "訂單總金額超出允許範圍", ex);
        }

        // 建立訂單物件
        Order order = new Order();

        order.buyerId = buyerId;
        order.sellerId = sellerId;
        order.buyerName = buyerName;
        order.sellerName = sellerName;

        order.createdAt = Instant.now();
        order.items = List.copyOf(items);

        order.shippingCode = shippingCode;
        order.shippingMethod = shippingCode;
        order.shippingInfo = shippingInfo == null
                ? Map.of()
                : Map.copyOf(shippingInfo);

        order.shippingFee = shippingFee;
        order.subtotal = subtotal;
        order.totalAmount = totalAmount;

        // 尚未整合付款功能，不能假裝已付款
        order.paymentMethod = null;
        order.paymentStatus = "pending";

        // 尚未出貨
        order.shipmentStatus = "pending";

        // 訂單初始狀態
        order.status = "processing";

        // 建立物件時尚未實際扣庫存
        order.inventoryAdjusted = false;
        order.inventoryRestored = false;

        return order;
    }

    // 取得訂單資料
    public String getId() {
        return id;
    }

    public Long getBuyerId() {
        return buyerId;
    }

    public Long getSellerId() {
        return sellerId;
    }

    public String getBuyerName() {
        return buyerName;
    }

    public String getSellerName() {
        return sellerName;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public List<OrderItem> getItems() {
        return items;
    }

    public String getShippingCode() {
        return shippingCode;
    }

    public String getShippingMethod() {
        return shippingMethod;
    }

    public Map<String, String> getShippingInfo() {
        return shippingInfo;
    }

    public Integer getShippingFee() {
        return shippingFee;
    }

    public Integer getSubtotal() {
        return subtotal;
    }

    public Integer getTotalAmount() {
        return totalAmount;
    }

    public String getPaymentMethod() {
        return paymentMethod;
    }

    public String getPaymentStatus() {
        return paymentStatus;
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    public String getShipmentStatus() {
        return shipmentStatus;
    }

    public String getTracingNumber() {
        return tracingNumber;
    }

    public Instant getShippedAt() {
        return shippedAt;
    }

    public String getStatus() {
        return status;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public String getCancelStatus() {
        return cancelStatus;
    }

    public Long getRequestedBy() {
        return requestedBy;
    }

    public String getCancelReason() {
        return cancelReason;
    }

    public Instant getCancelRequestedAt() {
        return cancelRequestedAt;
    }

    public Instant getCancelRespondedAt() {
        return cancelRespondedAt;
    }

    public Long getCancelRespondedBy() {
        return cancelRespondedBy;
    }

    public boolean isInventoryAdjusted() {
        return inventoryAdjusted;
    }

    public boolean isInventoryRestored() {
        return inventoryRestored;
    }

    // 標記這張訂單的庫存已經成功扣除
    // 只能由正式下單流程在資料庫交易內呼叫
    public void markInventoryAdjusted() {
        this.inventoryAdjusted = true;
    }
}
