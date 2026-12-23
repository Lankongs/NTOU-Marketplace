package com.NTOUMarketplace.backend.product;

import java.time.Instant;
import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import jakarta.annotation.PostConstruct;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.transaction.annotation.Transactional;
import com.NTOUMarketplace.backend.auth.MemberRepository;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class MyAuctionsController {
    private final MongoTemplate db;
    private final MemberRepository members;

    public MyAuctionsController(MongoTemplate db, MemberRepository members) {
        this.db = db;
        this.members = members;
    }

    public record Entry(String id, String name, String image, Integer price, Instant endTime,
                        String state, String note, boolean available, String archiveId) {}

    @PostConstruct
    void ensureIndexes() {
        db.indexOps(AuctionArchive.class).createIndex(new Index()
                .on("productId", Sort.Direction.ASC).on("deleted", Sort.Direction.ASC).named("archive_product_deleted"));
        db.indexOps(AuctionArchive.class).createIndex(new Index()
                .on("participantIds", Sort.Direction.ASC).named("archive_participant_idx"));
        db.indexOps(AuctionArchive.class).createIndex(new Index()
                .on("image", Sort.Direction.ASC).named("archive_image_idx"));
    }

    @GetMapping("/api/me/auctions")
    @Transactional(transactionManager = "mongoTransactionManager", readOnly = true)
    public List<Entry> list(Authentication auth) {
        long memberId = members.find(auth.getName()).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入")).id();
        var query = Query.query(Criteria.where("type").is("auction").and("participantIds").is(memberId))
                .with(Sort.by(Sort.Direction.DESC, "endTime", "_id"));
        query.fields().exclude("participantIds").exclude("desc").exclude("shipping").exclude("tags");
        var products = db.find(query, Product.class);
        var soldIds = products.stream().filter(p -> "sold".equals(p.getStatus())).map(Product::getId).toList();
        var winners = new HashMap<String, Long>();
        if (!soldIds.isEmpty()) {
            var awards = Query.query(Criteria.where("_id").in(soldIds));
            db.find(awards, AuctionAward.class).forEach(award -> winners.put(award.id(), award.buyerId()));
        }
        Instant now = Instant.now();
        var result = new ArrayList<Entry>();
        for (var product : products) {
            // 舊版已結標商品可顯示當時結果，但不在此補發得標資格。
            Long winner = winners.getOrDefault(product.getId(), product.getHighestBidderId());
            result.add(entry(product, "sold".equals(product.getStatus()) && Long.valueOf(memberId).equals(winner), now));
        }
        var archived = Query.query(Criteria.where("participantIds").is(memberId));
        archived.fields().exclude("participantIds").exclude("snapshot");
        for (var past : db.find(archived, AuctionArchive.class)) {
            result.add(new Entry(past.productId(), past.name(), past.image(), past.price(), past.endTime(),
                    Long.valueOf(memberId).equals(past.winnerId()) ? "won" : "lost",
                    past.winnerId() == null ? "原場次已取消，保留紀錄" : "商品已刪除，保留結標紀錄", false, past.id()));
        }
        result.sort(Comparator.comparing(Entry::endTime, Comparator.nullsLast(Comparator.reverseOrder())));
        return result;
    }

    static Entry entry(Product p, boolean won, Instant now) {
        boolean hidden = "delisted".equals(p.getStatus());
        boolean sold = "sold".equals(p.getStatus());
        boolean pending = p.isAuctionHold() || (!hidden && !sold && !p.isAuctionClosed());
        String state = won ? "won" : pending ? "active" : "lost";
        String note = "";
        if (p.isAuctionHold()) note = "暫停中，等待管理員處理";
        else if (hidden) note = "競標已取消或下架";
        else if (pending && p.getEndTime() != null && !p.getEndTime().isAfter(now)) note = "等待結標";
        return new Entry(p.getId(), p.getName(), p.getImage(), p.getCurrentPrice(),
                p.getEndTime(), state, note, !hidden, null);
    }
}
