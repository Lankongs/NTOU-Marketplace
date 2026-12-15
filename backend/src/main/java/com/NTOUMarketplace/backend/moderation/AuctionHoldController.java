package com.NTOUMarketplace.backend.moderation;

import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.report.ReportService;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.List;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import static org.springframework.data.mongodb.core.query.Query.query;
import static org.springframework.data.mongodb.core.query.Criteria.where;

@RestController
@RequestMapping("/api/admin/auction-holds")
public class AuctionHoldController {
    private final MongoTemplate db;
    private final ReportService reports;

    public AuctionHoldController(MongoTemplate db, ReportService reports) {
        this.db = db;
        this.reports = reports;
    }

    public record Hold(String id, String name, Long seller, Long bidder, Integer price, Instant endTime) {}
    public record Reason(@NotBlank @Size(max=500) String reason) {}

    @GetMapping
    public List<Hold> list(Authentication auth) {
        reports.actor(auth, true);
        return db.find(query(where("auctionHold").is(true)), Product.class).stream()
                .map(p -> new Hold(p.getId(), p.getName(), p.getSellerId(), p.getHighestBidderId(),
                        p.getCurrentPrice(), p.getEndTime())).toList();
    }

    @PostMapping("/{id}/cancel")
    @Transactional(transactionManager="mongoTransactionManager")
    public Hold cancel(Authentication auth, @PathVariable String id, @Valid @RequestBody Reason reason) {
        long admin = reports.actor(auth, true);
        var p = db.findAndModify(query(where("_id").is(id).and("auctionHold").is(true)),
                new Update().set("auctionHold", false).set("cancelledByAdmin", admin)
                        .set("auctionCancelReason", reason.reason().strip()).set("auctionCancelledAt", Instant.now()),
                Product.class);
        if (p == null) throw new ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT);
        ListingSuspension.inform(db, p, "經管理員審核，競標已取消");
        return new Hold(p.getId(), p.getName(), p.getSellerId(), p.getHighestBidderId(), p.getCurrentPrice(), p.getEndTime());
    }
}
