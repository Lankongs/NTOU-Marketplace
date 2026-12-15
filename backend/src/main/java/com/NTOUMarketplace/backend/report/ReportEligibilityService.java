package com.NTOUMarketplace.backend.report;

import java.time.Instant;
import java.util.List;
import com.NTOUMarketplace.backend.order.Order;
import com.NTOUMarketplace.backend.product.Product;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import static com.NTOUMarketplace.backend.report.Report.Violation.*;
import static org.springframework.http.HttpStatus.*;

@Service
public class ReportEligibilityService {
    private final MongoTemplate db;
    public ReportEligibilityService(MongoTemplate db) { this.db = db; }

    record Relation(String reference, long other, List<Report.Violation> types, Report.Snapshot snapshot) {}

    Relation resolve(long me, String orderId, String productId) {
        if ((orderId == null) == (productId == null) ||
                !(orderId == null ? productId : orderId).matches("[A-Za-z0-9_-]{1,100}")) {
            throw new ResponseStatusException(BAD_REQUEST, "請指定一筆訂單或一項競標");
        }
        if (orderId != null) {
            Order o = db.findById(orderId, Order.class);
            if (o == null || o.getBuyerId() == null || o.getSellerId() == null ||
                    o.getBuyerId().equals(o.getSellerId()) ||
                    (me != o.getBuyerId() && me != o.getSellerId())) throw denied();
            boolean buyer = me == o.getBuyerId();
            return new Relation(o.getId(), buyer ? o.getSellerId() : o.getBuyerId(),
                    buyer ? List.of(SELLER_NON_DELIVERY, SELLER_REFUSED_TRANSACTION, OTHER)
                          : List.of(BUYER_NON_PAYMENT, BUYER_FAILED_TO_COLLECT, OTHER),
                    new Report.Snapshot(o.getStatus(), o.getPaymentStatus(), o.getShipmentStatus(),
                            o.getItems().stream().map(i -> i.getProductId() + " · " + i.getName()
                                    + " × " + i.getQuantity()).toList(),
                            o.getTotalAmount(), o.getCreatedAt(), null, null));
        }
        Product p = db.findById(productId, Product.class);
        if (p == null || !"auction".equals(p.getType()) || p.getSellerId() == null) throw denied();
        boolean settled = "sold".equals(p.getStatus()) && p.getHighestBidderId() != null &&
                p.getEndTime() != null && !p.getEndTime().isAfter(Instant.now());
        boolean seller = me == p.getSellerId();
        boolean highest = Long.valueOf(me).equals(p.getHighestBidderId());
        if (seller && (!settled || highest)) throw denied();
        if (!seller && !highest && (p.getParticipantIds() == null ||
                !p.getParticipantIds().contains(me))) throw denied();
        var types = seller ? List.of(BUYER_ABANDONED_AUCTION, BUYER_FAILED_TO_ORDER, OTHER)
                : highest && settled ? List.of(SELLER_REFUSED_TRANSACTION, OTHER)
                : List.of(SELLER_IMPROPER_DELIST, OTHER);
        return new Relation(p.getId(), seller ? p.getHighestBidderId() : p.getSellerId(), types,
                new Report.Snapshot(p.getStatus(), null, null, List.of(String.valueOf(p.getName())),
                        p.getCurrentPrice(), p.getEndTime(), p.getBidCount(), p.getHighestBidderId()));
    }

    private ResponseStatusException denied() {
        return new ResponseStatusException(FORBIDDEN, "無可驗證的交易關聯");
    }
}
