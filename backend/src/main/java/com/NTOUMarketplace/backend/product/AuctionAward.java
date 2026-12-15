package com.NTOUMarketplace.backend.product;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** 僅由結標交易建立。舊商品的 sold 狀態本身不構成履約資格。 */
@Document("auction_awards")
public record AuctionAward(@Id String id, long buyerId, long sellerId, int price, Instant awardedAt,
        String orderId, boolean reported) {
    public static AuctionAward from(Product p, Instant now) {
        return new AuctionAward(p.getId(), p.getHighestBidderId(), p.getSellerId(),
                p.getCurrentPrice(), now, null, false);
    }
}
