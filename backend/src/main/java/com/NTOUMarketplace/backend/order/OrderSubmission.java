
package com.NTOUMarketplace.backend.order;

import java.time.Instant;
import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

// 記錄一次結帳提交，防止相同請求重複建立訂單
@Document(collection = "order_submissions")
public class OrderSubmission {

    // 使用 buyerId + requestKey 作為唯一識別碼
    @Id
    private String id;

    // 提交訂單的買家
    private Long buyerId;

    // 前端提供的結帳請求識別碼
    private String requestKey;

    // 此次結帳建立的訂單 ID
    private List<String> orderIds;

    // 提交狀態：pending、processing、completed、cancelled
    private String status;

    // 建立時間
    private Instant createdAt;

    // 供 MongoDB 讀取資料時使用
    public OrderSubmission() {
    }

    // 建立一筆新的結帳提交紀錄
    public static OrderSubmission create(
            Long buyerId,
            String requestKey) {

        OrderSubmission submission = new OrderSubmission();

        submission.id = buyerId + ":" + requestKey;
        submission.buyerId = buyerId;
        submission.requestKey = requestKey;
        submission.orderIds = List.of();
        submission.status = "processing";
        submission.createdAt = Instant.now();

        return submission;
    }

    // 標記此筆結帳已完成，並保存建立的訂單 ID
    public void markCompleted(List<String> orderIds) {

        if (orderIds == null || orderIds.isEmpty()) {
            throw new IllegalArgumentException(
                    "完成的結帳必須包含訂單 ID");
        }

        if (orderIds.stream().anyMatch(
                id -> id == null || id.isBlank())) {
            throw new IllegalArgumentException(
                    "訂單 ID 不正確");
        }

        this.orderIds = List.copyOf(orderIds);
        this.status = "completed";
    }


    // 在交易外先登記請求，這筆 UUID 立刻可以被查詢或安全註銷。
    public static OrderSubmission createPending(Long buyerId, String requestKey) {
        OrderSubmission submission = create(buyerId, requestKey);
        submission.status = "pending";
        return submission;
    }

    // 建立一筆已註銷的 UUID 紀錄。
    // 保留在資料庫中，阻止同一 UUID 日後重新建立訂單。
    public static OrderSubmission createCancelled(
            Long buyerId,
            String requestKey) {

        OrderSubmission submission =
                create(buyerId, requestKey);

        submission.status = "cancelled";

        return submission;
    }


    public String getId() {
        return id;
    }

    public Long getBuyerId() {
        return buyerId;
    }

    public String getRequestKey() {
        return requestKey;
    }

    public List<String> getOrderIds() {
        return orderIds;
    }

    public String getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
