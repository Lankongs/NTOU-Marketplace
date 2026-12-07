package com.NTOUMarketplace.backend.product;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.NTOUMarketplace.backend.notification.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * 競標交易專屬服務：負責出價驗證、防併發原子更新、競標通知與後續結標流程。
 */
@Service
public class AuctionService {

    private static final Logger log = LoggerFactory.getLogger(AuctionService.class);

    private final ProductRepository productRepository;
    private final MongoTemplate mongoTemplate;
    private final NotificationService notificationService;

    public AuctionService(
            ProductRepository productRepository,
            MongoTemplate mongoTemplate,
            NotificationService notificationService) {
        this.productRepository = productRepository;
        this.mongoTemplate = mongoTemplate;
        this.notificationService = notificationService;
    }

    /**
     * 競標商品出價（每次出價皆須 >= 目前價格 + 每標最低增額）。
     * 使用 MongoDB 原子條件更新防範多人同毫秒搶價覆蓋，成功後通知賣家。
     */
    public Product placeBid(String productId, Long bidderId, Integer amount) {
        if (bidderId == null || bidderId <= 0) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }

        String normalizedId = normalize(productId);
        if (normalizedId == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到商品");
        }

        if (amount == null || amount <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "請輸入有效的出價金額。");
        }

        Product existing = productRepository.findById(normalizedId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到商品"));

        if (!"auction".equals(existing.getType())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "只有競標商品可以出價。");
        }

        if (existing.getSellerId() != null && existing.getSellerId().equals(bidderId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "不能對自己的商品出價。");
        }

        if ("sold".equals(existing.getStatus()) || "delisted".equals(existing.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "此商品已結標或已下架，無法繼續出價。");
        }

        Instant now = Instant.now();
        if (existing.getEndTime() == null || !existing.getEndTime().isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "此商品競標已截止，無法繼續出價。");
        }

        if (bidderId.equals(existing.getHighestBidderId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "你目前已經是最高出價者。");
        }

        int restrictedMinutes = existing.getRestrictedMinutes() != null ? existing.getRestrictedMinutes() : 0;
        boolean inRestrictedWindow = restrictedMinutes > 0
            && Duration.between(now, existing.getEndTime())
                .compareTo(Duration.ofMinutes(restrictedMinutes)) <= 0;

        if (inRestrictedWindow) {
            List<Long> participants = existing.getParticipantIds();
            if (participants == null || !participants.contains(bidderId)) {
                throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "已進入結標前 " + restrictedMinutes + " 分鐘壓哨階段，僅限先前有出價紀錄者可繼續出價。"
                );
            }
        }

        int activePrice = resolveActivePrice(existing);
        int bidIncrement = resolveBidIncrement(existing);
        long minRequired = (long) activePrice + bidIncrement;
        if (amount < minRequired) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "出價增額不足，最低出價需達 NT$ " + minRequired + "。"
            );
        }

        Product updated = atomicPlaceBid(normalizedId, bidderId, amount, bidIncrement, now, inRestrictedWindow);
        if (updated == null) {
            throwConflictWithLatestState(normalizedId, bidderId);
        }

        notifySellerBidPlaced(updated);
        return updated;
    }

    private Product atomicPlaceBid(
            String productId,
            Long bidderId,
            int amount,
            int bidIncrement,
            Instant now,
            boolean inRestrictedWindow) {

        int maxAllowedCurrentPrice = amount - bidIncrement;
        List<Criteria> conditions = new ArrayList<>();
        conditions.add(Criteria.where("_id").is(productId));
        conditions.add(Criteria.where("type").is("auction"));
        conditions.add(new Criteria().orOperator(
            Criteria.where("status").is("selling"),
            Criteria.where("status").exists(false),
            Criteria.where("status").is(null)
        ));
        conditions.add(Criteria.where("endTime").gt(now));
        conditions.add(Criteria.where("highestBidderId").ne(bidderId));
        conditions.add(new Criteria().orOperator(
            Criteria.where("currentPrice").lte(maxAllowedCurrentPrice),
            new Criteria().andOperator(
                new Criteria().orOperator(
                    Criteria.where("currentPrice").exists(false),
                    Criteria.where("currentPrice").is(null)
                ),
                Criteria.where("startPrice").lte(maxAllowedCurrentPrice)
            )
        ));
        if (inRestrictedWindow) {
            conditions.add(Criteria.where("participantIds").is(bidderId));
        }

        Query query = Query.query(new Criteria().andOperator(conditions.toArray(new Criteria[0])));
        Update update = new Update()
            .set("currentPrice", amount)
            .set("highestBidderId", bidderId)
            .inc("bidCount", 1)
            .addToSet("participantIds", bidderId);

        return mongoTemplate.findAndModify(
            query,
            update,
            FindAndModifyOptions.options().returnNew(true),
            Product.class
        );
    }

    private void throwConflictWithLatestState(String productId, Long bidderId) {
        Product latest = productRepository.findById(productId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到商品"));

        if ("sold".equals(latest.getStatus())
                || "delisted".equals(latest.getStatus())
                || latest.getEndTime() == null
                || !latest.getEndTime().isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "此商品已結標或已下架，無法繼續出價。");
        }
        if (bidderId.equals(latest.getHighestBidderId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "你目前已經是最高出價者。");
        }
        throw new ResponseStatusException(
            HttpStatus.CONFLICT,
            "目前最高出價已更新為 NT$ " + resolveActivePrice(latest) + "，請重新出價。"
        );
    }

    private void notifySellerBidPlaced(Product product) {
        if (product.getSellerId() == null || product.getSellerId() <= 0) {
            return;
        }
        try {
            notificationService.notifyBidPlaced(
                product.getSellerId(),
                product.getId(),
                product.getName()
            );
        } catch (RuntimeException ex) {
            log.warn("出價成功但建立賣家通知失敗: productId={}", product.getId(), ex);
        }
    }

    private int resolveActivePrice(Product product) {
        if (product.getCurrentPrice() != null) {
            return product.getCurrentPrice();
        }
        return product.getStartPrice() != null ? product.getStartPrice() : 0;
    }

    private int resolveBidIncrement(Product product) {
        return product.getBidIncrement() != null && product.getBidIncrement() >= 1
            ? product.getBidIncrement()
            : 1;
    }

    private String normalize(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }
}
