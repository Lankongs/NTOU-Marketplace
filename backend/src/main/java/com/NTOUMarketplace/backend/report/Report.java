package com.NTOUMarketplace.backend.report;

import java.time.Instant;
import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("reports")
public record Report(@Id String id, long reporterId, long reportedMemberId, Violation violationType,
        String productId, String orderId, String description, String evidenceText, Snapshot transactionSnapshot,
        Instant createdAt, String status, Long reviewedBy, Instant reviewedAt, Decision decision, String reviewReason,
        List<String> evidenceImageIds) {
    // 舊案件沒有附件欄位，讀取時統一回傳空清單。
    public Report {
        evidenceImageIds = evidenceImageIds == null ? List.of() : List.copyOf(evidenceImageIds);
    }

    public Report(String id, long reporterId, long reportedMemberId, Violation violationType,
            String productId, String orderId, String description, String evidenceText, Snapshot transactionSnapshot,
            Instant createdAt, String status, Long reviewedBy, Instant reviewedAt, Decision decision, String reviewReason) {
        this(id, reporterId, reportedMemberId, violationType, productId, orderId, description, evidenceText,
                transactionSnapshot, createdAt, status, reviewedBy, reviewedAt, decision, reviewReason, List.of());
    }

    public enum Decision { REJECT, WARN, SUSPEND }
    public enum Violation {
        BUYER_ABANDONED_AUCTION, BUYER_FAILED_TO_ORDER, BUYER_NON_PAYMENT, BUYER_FAILED_TO_COLLECT,
        SELLER_IMPROPER_DELIST, SELLER_REFUSED_TRANSACTION, SELLER_NON_DELIVERY, OTHER
    }
    public record Snapshot(String status, String payment, String shipment, List<String> products,
            Integer amount, Instant transactionTime, Integer bidCount, Long highestBidderId) {}
    public record View(String id, Violation violationType, String productId, String orderId,
            String description, Instant createdAt, String status, Instant reviewedAt, String result, List<String> evidenceImageIds) {}
    public View view() {
        return new View(id, violationType, productId, orderId, description, createdAt, status,
                reviewedAt, decision == Decision.REJECT ? reviewReason : null, evidenceImageIds);
    }
}
