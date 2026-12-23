package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.report.Report;
import java.time.Duration;
import java.time.Instant;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import static org.springframework.data.mongodb.core.query.Criteria.where;

// 與舉報寫入同一個 MongoDB 交易。多件舉報共用第一次暫停的時間。
public final class ReceiptHolds {
    private ReceiptHolds() {}

    static boolean hasOpenOrConfirmed(MongoTemplate db, String id) {
        return db.exists(Query.query(where("orderId").is(id)
                .and("status").in("PENDING","CONFIRMED")), Report.class);
    }

    public static void sync(MongoTemplate db, Report report) {
        String id = report.orderId();
        if (id == null) return;
        Order order = db.findById(id, Order.class);
        if (order == null || !"processing".equals(order.getStatus())
                || "meet".equals(order.getShippingCode())) return;

        // 即使已有暫停仍寫入版本號，避免兩筆同時審核各自忽略最後一件案件。
        Update change = new Update().inc("receiptReviewVersion", 1);
        Instant now = Instant.now();
        if ("CONFIRMED".equals(report.status())) {
            change.set("receiptBlocked", true).unset("autoCompleteAt").unset("receiptPausedAt");
        } else if ("PENDING".equals(report.status())) {
            if (order.getReceiptPausedAt() == null && !order.isReceiptBlocked()) {
                change.set("receiptPausedAt", now);
            }
        } else if (!order.isReceiptBlocked() && !hasOpenOrConfirmed(db, id)) {
            if (order.getReceiptPausedAt() != null && order.getAutoCompleteAt() != null) {
                Duration pause = Duration.between(order.getReceiptPausedAt(), now);
                if (!pause.isNegative()) change.set("autoCompleteAt", order.getAutoCompleteAt().plus(pause));
            }
            change.unset("receiptPausedAt");
        }
        db.updateFirst(Query.query(where("_id").is(id).and("status").is("processing")), change, Order.class);
    }
}
