package com.NTOUMarketplace.backend.product;

import java.time.Instant;
import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.mapping.Document;

/** 原商品即將刪除或重設場次時，同一交易保留舊場次。此摘要不授予下單資格。 */
@Document("auction_archives")
public record AuctionArchive(@Id String id, String productId, String name, String image,
        Integer price, Instant startTime, Instant endTime, List<Long> participantIds,
        Long winnerId, Instant archivedAt, Product snapshot, Boolean deleted) {

    static void preserve(MongoTemplate db, Product p) {
        preserve(db, p, false);
    }

    static void preserve(MongoTemplate db, Product p, boolean deleted) {
        if (!"auction".equals(p.getType())) return;
        if (!deleted && (p.getParticipantIds() == null || p.getParticipantIds().isEmpty())) return;
        Long winner = null;
        if ("sold".equals(p.getStatus())) {
            var award = db.findById(p.getId(), AuctionAward.class);
            winner = award == null ? p.getHighestBidderId() : Long.valueOf(award.buyerId());
        }
        db.insert(new AuctionArchive(null, p.getId(), p.getName(), p.getImage(), p.getCurrentPrice(),
                p.getStartTime(), p.getEndTime(), p.getParticipantIds(), winner, Instant.now(), p, deleted));
    }
}
