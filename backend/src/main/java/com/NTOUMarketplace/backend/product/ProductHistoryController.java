package com.NTOUMarketplace.backend.product;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.tracking.ProductFollow;
import java.time.Instant;
import java.util.List;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** 歷史頁與公開詳情分開，不觸發結算，也不傳送內部會員編號。 */
@RestController
public class ProductHistoryController {
    private final MongoTemplate db;
    private final MemberRepository members;

    public ProductHistoryController(MongoTemplate db, MemberRepository members) {
        this.db = db;
        this.members = members;
    }

    public record History(String id, String name, String type, String image, String desc,
                          List<String> tags, List<String> shipping, Integer price, Integer currentPrice,
                          Instant startTime, Instant endTime, String sellerName, String result) {}

    private ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到歷史商品");
    }

    @GetMapping("/api/product-history/{id}")
    public History read(@PathVariable String id, @RequestParam(required = false) String archiveId,
                        Authentication auth) {
        var me = members.find(auth.getName()).orElseThrow(this::missing).id();
        AuctionArchive past = null;
        Product p;
        if (archiveId != null) {
            past = db.findById(archiveId, AuctionArchive.class);
            if (past == null || !id.equals(past.productId())) throw missing();
            p = past.snapshot();
        } else {
            p = db.findById(id, Product.class);
            if (p == null) {
                past = db.findOne(org.springframework.data.mongodb.core.query.Query.query(
                        org.springframework.data.mongodb.core.query.Criteria.where("productId").is(id)
                                .and("deleted").is(true)), AuctionArchive.class);
                if (past == null) throw missing();
                p = past.snapshot();
            } else if (!"delisted".equals(p.getStatus())) throw missing();
        }
        var participants = past == null ? p.getParticipantIds() : past.participantIds();
        boolean seller = p != null && Long.valueOf(me).equals(p.getSellerId());
        boolean bidder = participants != null && participants.contains(me);
        if (!seller && !bidder) {
            var follow = db.findById(ProductFollow.key(me, id), ProductFollow.class);
            boolean following = follow != null && (past == null || (follow.createdAt() != null
                    && past.archivedAt() != null && !follow.createdAt().isAfter(past.archivedAt())));
            boolean reviewer = auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))
                    && members.isAdmin(me);
            if (!following && !reviewer) throw missing();
        }
        if (p == null) {
            return new History(id, past.name(), "auction", past.image(), null, List.of(), List.of(),
                    null, past.price(), past.startTime(), past.endTime(), null, "舊場次 · 僅保留摘要");
        }
        String sellerName = p.getSellerId() == null ? null :
                members.findById(p.getSellerId()).map(MemberRepository.Member::displayName).orElse(null);
        String result = past != null ? (Boolean.TRUE.equals(past.deleted()) ? "已刪除" : "原場次已結束")
                : p.isAuctionHold() ? "競標暫停中" : "已下架";
        if ("sold".equals(p.getStatus())) result += " · 已售出";
        return new History(id, p.getName(), p.getType(), p.getImage(), p.getDesc(), p.getTags(),
                p.getShipping(), p.getPrice(), p.getCurrentPrice(), p.getStartTime(), p.getEndTime(),
                sellerName, result);
    }
}
