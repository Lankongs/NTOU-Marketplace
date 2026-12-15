package com.NTOUMarketplace.backend.report;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.notification.Notification;
import com.NTOUMarketplace.backend.product.AuctionAward;
import com.NTOUMarketplace.backend.product.Product;
import java.time.*;
import java.util.List;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.data.mongodb.MongoTransactionManager;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

@Component
public class AwardDeadline {
    private final MongoTemplate db;
    private final TransactionTemplate tx;

    public AwardDeadline(MongoTemplate db, MongoTransactionManager manager) {
        this.db = db;
        this.tx = new TransactionTemplate(manager);
    }

    @Scheduled(fixedDelayString="${auction.awards.check-ms:60000}", initialDelay=30000)
    public void check() {
        Instant now = Instant.now();
        var due = query(where("reported").is(false).and("orderId").is(null)
                .and("awardedAt").lte(now.minus(Duration.ofHours(72)))).limit(100);
        for (var a : db.find(due, AuctionAward.class)) {
            tx.executeWithoutResult(status -> flag(a, now));
        }
    }

    private void flag(AuctionAward a, Instant now) {
        // 與履約下單競爭同一資格，逾期只建立待審案件，不使資格失效。
        var claimed = db.updateFirst(query(where("_id").is(a.id()).and("orderId").is(null)
                .and("reported").is(false)), new Update().set("reported", true), AuctionAward.class);
        if (claimed.getModifiedCount() != 1) return;
        if (db.exists(query(where("productId").is(a.id()).and("reportedMemberId").is(a.buyerId())
                .and("status").in("PENDING", "CONFIRMED").and("violationType").in(Report.Violation.BUYER_FAILED_TO_ORDER, Report.Violation.BUYER_ABANDONED_AUCTION)),
                Report.class)) return;
        var p = db.findById(a.id(), Product.class);
        String id = "deadline-" + a.id();
        // 0 為系統，不冒用賣家名義。
        db.insert(new Report(id, 0, a.buyerId(), Report.Violation.BUYER_FAILED_TO_ORDER, a.id(), null,
                "系統待確認：得標後已超過 72 小時未下單", "得標時間 " + a.awardedAt() + "，請先確認目前履約情形。",
                new Report.Snapshot("sold", null, null, List.of(p == null ? a.id() : p.getName()),
                        a.price(), a.awardedAt(), p == null ? null : p.getBidCount(), a.buyerId()),
                now, "PENDING", null, null, null, null));
        for (var role : db.find(query(where("role").is("ADMIN")), MemberRepository.Role.class))
            db.insert(new Notification(role.id(), "REPORT_RECEIVED", "得標逾期待審", "請確認是否已補下單。",
                    now, "ADMIN_REPORT", id));
    }
}
