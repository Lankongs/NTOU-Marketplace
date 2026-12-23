package com.NTOUMarketplace.backend.product;

import jakarta.annotation.PostConstruct;
import java.time.Duration;
import com.mongodb.MongoException;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.LinkedHashSet;
import java.util.Set;
import com.NTOUMarketplace.backend.notification.Notification;
import com.NTOUMarketplace.backend.notification.NotificationType;
import com.NTOUMarketplace.backend.notification.OrderNotificationStream;
import org.springframework.data.mongodb.core.BulkOperations;
import com.NTOUMarketplace.backend.moderation.TradingGuard;
import java.time.Instant;
import com.NTOUMarketplace.backend.tracking.ProductFollow;
import java.util.ArrayList;
import java.util.List;

import com.NTOUMarketplace.backend.notification.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * 競標交易專屬服務：負責出價驗證、防併發原子更新、原子結標與競標通知。
 */
@Service
public class AuctionService {

    public static final int DEFAULT_SETTLEMENT_BATCH_SIZE = 100;
    private static final Logger log = LoggerFactory.getLogger(AuctionService.class);

    private final ProductRepository productRepository;
    private final MongoTemplate mongoTemplate;
    private final NotificationService notificationService;
    private final AuctionStreamService auctionStreamService;
    private final ProductCatalogStreamService productCatalogStreamService;

    private static class ExpiredBid extends ResponseStatusException {
        ExpiredBid() { super(HttpStatus.CONFLICT, "此商品競標已截止，無法繼續出價。"); }
    }

    private record SettlementResult(Product product, boolean settledNow) {}

    public AuctionService(
            ProductRepository productRepository,
            MongoTemplate mongoTemplate,
            NotificationService notificationService,
            AuctionStreamService auctionStreamService) {
        this(productRepository, mongoTemplate, notificationService, auctionStreamService, null);
    }

    @Autowired
    public AuctionService(
            ProductRepository productRepository,
            MongoTemplate mongoTemplate,
            NotificationService notificationService,
            AuctionStreamService auctionStreamService,
            ProductCatalogStreamService productCatalogStreamService) {
        this.productRepository = productRepository;
        this.mongoTemplate = mongoTemplate;
        this.notificationService = notificationService;
        this.auctionStreamService = auctionStreamService;
        this.productCatalogStreamService = productCatalogStreamService;
    }

    @Autowired
    private OrderNotificationStream noticeStream;

    private TransactionTemplate settlementTx;

    @Autowired
    void configureSettlementTransactions(MongoTransactionManager manager) {
        settlementTx = new TransactionTemplate(manager);
    }

    @PostConstruct
    void ensureIndexes() {
        mongoTemplate.indexOps(ProductFollow.class).createIndex(new Index()
            .on("productId", Sort.Direction.ASC).named("follow_product_idx"));
        mongoTemplate.indexOps(Product.class).createIndex(new Index()
            .on("participantIds", Sort.Direction.ASC).named("auction_participant_idx"));
        mongoTemplate.indexOps(Notification.class).createIndex(new Index()
            .on("recipientId", Sort.Direction.ASC).on("targetId", Sort.Direction.ASC)
            .on("type", Sort.Direction.ASC).on("readAt", Sort.Direction.ASC)
            .named("auction_notice_unread_idx"));
        mongoTemplate.indexOps(Product.class).createIndex(
            new Index()
                .on("type", Sort.Direction.ASC)
                .on("status", Sort.Direction.ASC)
                .on("endTime", Sort.Direction.ASC)
                .named("products_auction_expiry_idx")
        );
    }

    /**
     * 競標商品出價（每次出價皆須 >= 目前價格 + 每標最低增額）。
     * 使用 MongoDB 原子條件更新防範多人同毫秒搶價覆蓋，成功後通知賣家、其他出價者及追蹤者。
     */
    // 截止後出價須回覆 409，但已完成的結標仍應提交。
    @org.springframework.transaction.annotation.Transactional(transactionManager = "mongoTransactionManager",
            noRollbackFor = ExpiredBid.class)
    public Product placeBid(String productId, Long bidderId, Integer amount) {
        return BidRetry.beforeCommit(() -> placeBidOnce(productId, bidderId, amount));
    }

    private Product placeBidOnce(String productId, Long bidderId, Integer amount) {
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
            if (existing.getEndTime() != null) {
                settleIfExpired(existing);
            }
            throw new ExpiredBid();
        }

        TradingGuard.requireBidAllowed(mongoTemplate, bidderId, existing.getSellerId());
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

        // 同一場首次成功出價才自動追蹤。取消後再出價不覆蓋會員選擇。
        if (existing.getParticipantIds() == null || !existing.getParticipantIds().contains(bidderId)) {
            String key = ProductFollow.key(bidderId, updated.getId());
            mongoTemplate.upsert(Query.query(Criteria.where("_id").is(key)),
                new Update().setOnInsert("memberId", bidderId)
                    .setOnInsert("productId", updated.getId()).setOnInsert("createdAt", now),
                ProductFollow.class);
        }
        notifyNewBid(updated, existing.getHighestBidderId());
        TradingGuard.afterCommit(() -> broadcastBidSafely(updated));
        return updated;
    }

    /**
     * 若競標商品已超過結標時間且尚未結算，以原子更新轉為 sold（有得標者）或 delisted（流標）。
     * 僅搶贏原子更新的第一個執行緒會發送得標與結標通知，其餘併發請求只取得最新狀態。
     */
    public Product settleIfExpired(Product product) {
        return settleWithRetry(product).product();
    }

    /**
     * 供排程定期呼叫：批次掃描已到期但尚未結算的競標商品（預設單批最多 100 筆）。
     */
    public int settleExpiredAuctions() {
        return settleExpiredAuctions(DEFAULT_SETTLEMENT_BATCH_SIZE);
    }

    public int settleExpiredAuctions(int batchSize) {
        int limit = Math.max(1, batchSize);
        Instant now = Instant.now();

        Query expiredQuery = Query.query(
            new Criteria().andOperator(
                Criteria.where("type").is("auction"),
                new Criteria().orOperator(
                    Criteria.where("status").is("selling"),
                    Criteria.where("status").exists(false),
                    Criteria.where("status").is(null)
                ),
                Criteria.where("endTime").lte(now)
            )
        ).limit(limit);

        List<Product> expired = mongoTemplate.find(expiredQuery, Product.class);
        int settledCount = 0;
        for (Product product : expired) {
            if (settleWithRetry(product).settledNow()) {
                settledCount++;
            }
        }
        return settledCount;
    }

    // 每件商品獨立提交。若由出價交易呼叫，沿用外層交易，不能在已失敗的交易內重試。
    private SettlementResult settleWithRetry(Product snapshot) {
        if (snapshot == null || snapshot.getId() == null || !"auction".equals(snapshot.getType())
                || "sold".equals(snapshot.getStatus()) || "delisted".equals(snapshot.getStatus())
                || snapshot.getEndTime() == null || snapshot.getEndTime().isAfter(Instant.now())) {
            return new SettlementResult(snapshot, false);
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return settleIfExpiredInternal(snapshot);
        }

        for (int attempt = 0; ; attempt++) {
            try {
                return settlementTx.execute(status -> {
                    // 其他請求可能已完成結標，先讀取新狀態，再決定是否寫入會員鎖與通知。
                    Product current = productRepository.findById(snapshot.getId()).orElse(null);
                    return current == null ? new SettlementResult(snapshot, false)
                            : settleIfExpiredInternal(current);
                });
            } catch (RuntimeException failure) {
                if (attempt >= 5 || !retryableSettlement(failure)) throw failure;
                long delay = 10L << attempt;
                try {
                    Thread.sleep(ThreadLocalRandom.current().nextLong(delay, delay * 2));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw failure;
                }
            }
        }
    }

    private static boolean retryableSettlement(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof MongoException mongo) {
                if (mongo.hasErrorLabel("UnknownTransactionCommitResult")) return false;
                if (mongo.getCode() == 112 || mongo.hasErrorLabel("TransientTransactionError")) return true;
            }
        }
        return false;
    }

    private SettlementResult settleIfExpiredInternal(Product product) {
        if (product == null
                || product.getId() == null
                || !"auction".equals(product.getType())
                || "sold".equals(product.getStatus())
                || "delisted".equals(product.getStatus())
                || product.getEndTime() == null) {
            return new SettlementResult(product, false);
        }

        Instant now = Instant.now();
        if (product.getEndTime().isAfter(now)) {
            return new SettlementResult(product, false);
        }

        boolean hasWinner = product.getHighestBidderId() != null;
        if (hasWinner) TradingGuard.requireActive(mongoTemplate, product.getSellerId(), product.getHighestBidderId());
        else TradingGuard.requireActive(mongoTemplate, product.getSellerId());
        String targetStatus = hasWinner ? "sold" : "delisted";

        List<Criteria> conditions = new ArrayList<>();
        conditions.add(Criteria.where("_id").is(product.getId()));
        conditions.add(Criteria.where("type").is("auction"));
        conditions.add(new Criteria().orOperator(
            Criteria.where("status").is("selling"),
            Criteria.where("status").exists(false),
            Criteria.where("status").is(null)
        ));
        conditions.add(Criteria.where("endTime").lte(now));
        if (hasWinner) {
            conditions.add(Criteria.where("highestBidderId").is(product.getHighestBidderId()));
        } else {
            conditions.add(new Criteria().orOperator(
                Criteria.where("highestBidderId").exists(false),
                Criteria.where("highestBidderId").is(null)
            ));
        }

        Query query = Query.query(new Criteria().andOperator(conditions.toArray(new Criteria[0])));
        Update update = new Update().set("status", targetStatus);

        Product settled = mongoTemplate.findAndModify(
            query,
            update,
            FindAndModifyOptions.options().returnNew(true),
            Product.class
        );

        if (settled != null) {
            if (hasWinner) mongoTemplate.insert(AuctionAward.from(settled, now));
            notifyAuctionSettled(settled);
            TradingGuard.afterCommit(() -> broadcastEndedSafely(settled));
            return new SettlementResult(settled, true);
        }

        Product latest = productRepository.findById(product.getId()).orElse(product);
        return new SettlementResult(latest, false);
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
            if (latest.getEndTime() != null) {
                settleIfExpired(latest);
            }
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

    private Set<Long> otherBidders(Product product) {
        Set<Long> ids = new LinkedHashSet<>();
        if (product.getParticipantIds() != null) ids.addAll(product.getParticipantIds());
        ids.removeIf(id -> id == null || id <= 0 || id.equals(product.getSellerId())
                || id.equals(product.getHighestBidderId()));
        return ids;
    }

    private void refreshAfterCommit(Set<Long> ids) {
        if (noticeStream != null) TradingGuard.afterCommit(() -> ids.forEach(noticeStream::auctionChanged));
    }

    // 同一商品的出價由商品文件的交易寫入序列化。只更新未讀通知，保留已讀歷史。
    private void notifyNewBid(Product product, Long previousLeader) {
        Set<Long> recipients = otherBidders(product);
        recipients.addAll(ProductAudience.followers(mongoTemplate, product.getId()));
        recipients.remove(product.getHighestBidderId());
        recipients.add(product.getSellerId());
        var batch = mongoTemplate.bulkOps(BulkOperations.BulkMode.ORDERED, Notification.class);
        Instant now = Instant.now();
        String text = "「" + product.getName() + "」有新出價";
        String price = String.format(java.util.Locale.US, "，目前最高價 NT$ %,d。", product.getCurrentPrice());
        for (Long id : recipients) {
            boolean seller = id.equals(product.getSellerId());
            String type = (seller ? NotificationType.BID_PLACED : NotificationType.BID_UPDATED).name();
            String title = !seller && id.equals(previousLeader) ? "你的出價已被超越" : "商品有新出價";
            Query unread = Query.query(Criteria.where("recipientId").is(id).and("type").is(type)
                .and("targetType").is("PRODUCT").and("targetId").is(product.getId()).and("readAt").is(null));
            batch.upsert(unread, new Update().set("title", title)
                .set("content", text + (seller ? "。" : price)).set("createdAt", now));
        }
        batch.execute();
        refreshAfterCommit(recipients);
    }

    private void notifyAuctionSettled(Product product) {
        Set<Long> recipients = otherBidders(product);
        String name = "「" + product.getName() + "」";
        boolean sold = "sold".equals(product.getStatus()) && product.getHighestBidderId() != null;
        if (sold) {
            if (!recipients.isEmpty()) {
                Instant now = Instant.now();
                mongoTemplate.insert(recipients.stream().map(id -> new Notification(id,
                    NotificationType.AUCTION_LOST.name(), "競標已結束",
                    name + "競標已結束，你未得標。", now, "PRODUCT", product.getId())).toList(), Notification.class);
            }
            notificationService.notifyAuctionWon(product.getHighestBidderId(), product.getId(), product.getName());
            recipients.add(product.getHighestBidderId());
        }
        notificationService.createNotification(product.getSellerId(), NotificationType.AUCTION_ENDED.name(),
            "商品競標已結束", name + (sold ? "已售出。" : "無人出價，已流標。"), "PRODUCT", product.getId());
        recipients.add(product.getSellerId());
        refreshAfterCommit(recipients);
    }

    private void broadcastBidSafely(Product updated) {
        try {
            auctionStreamService.broadcastBid(updated);
        } catch (RuntimeException ex) {
            log.warn("出價成功但推播即時價格失敗: productId={}", updated.getId(), ex);
        }
        if (productCatalogStreamService != null) {
            try {
                productCatalogStreamService.broadcastUpsert(updated);
            } catch (RuntimeException ex) {
                log.warn("出價成功但推播公開列表價格更新失敗: productId={}", updated.getId(), ex);
            }
        }
    }

    private void broadcastEndedSafely(Product settled) {
        try {
            auctionStreamService.broadcastEnded(settled);
        } catch (RuntimeException ex) {
            log.warn("結標成功但推播即時結標事件失敗: productId={}", settled.getId(), ex);
        }
        if (productCatalogStreamService != null) {
            try {
                if ("delisted".equals(settled.getStatus())) {
                    productCatalogStreamService.broadcastRemove(settled);
                } else {
                    productCatalogStreamService.broadcastUpsert(settled);
                }
            } catch (RuntimeException ex) {
                log.warn("結標成功但推播公開列表狀態更新失敗: productId={}", settled.getId(), ex);
            }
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
