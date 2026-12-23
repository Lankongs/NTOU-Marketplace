package com.NTOUMarketplace.backend.moderation;

import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.notification.Notification;
import java.time.Instant;
import java.util.*;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.*;
import static org.springframework.data.mongodb.core.query.Query.query;
import static org.springframework.data.mongodb.core.query.Criteria.where;

public final class ListingSuspension {
    private ListingSuspension() {}

    public static void freeze(MongoTemplate db, long id) {
        TradingGuard.touch(db, id);
        // 直購商品復權後由賣家自行重新上架。
        db.updateMulti(query(where("sellerId").is(id).and("type").is("direct").and("status").is("selling")),
                new Update().set("status", "delisted"), Product.class);
        var relevant = new Criteria().orOperator(where("sellerId").is(id), where("highestBidderId").is(id));
        var open = new Criteria().orOperator(where("status").in("selling", null),
                where("sellerId").is(id).and("auctionHold").is(true));
        for (Product p : db.find(query(new Criteria().andOperator(where("type").is("auction"), relevant, open)), Product.class)) {
            boolean cancel = Objects.equals(id, p.getSellerId());
            db.updateFirst(query(where("_id").is(p.getId())), new Update().set("status", "delisted")
                    .set("auctionHold", !cancel).set("auctionClosed", true), Product.class);
            inform(db, p, cancel ? "競標取消" : "競標暫停，等待管理員處理");
        }
    }

    public static void inform(MongoTemplate db, Product p, String title) {
        Set<Long> parties = new HashSet<>();
        parties.add(p.getSellerId());
        parties.add(p.getHighestBidderId());
        if (p.getParticipantIds() != null) parties.addAll(p.getParticipantIds());
        for (Long party : parties) if (party != null) {
            db.insert(new Notification(party, "SYSTEM", title, "商品「" + p.getName() + "」已停止接受出價。",
                    Instant.now(), "PRODUCT", p.getId()));
        }
    }
}
