package com.NTOUMarketplace.backend.moderation;

import java.util.Arrays;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static org.springframework.data.mongodb.core.query.Query.query;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/** 在呼叫端的 MongoDB 交易內取得相同會員的寫入衝突保護。 */
public final class TradingGuard {
    private TradingGuard() {}

    public static void touch(MongoTemplate db, long id) {
        db.upsert(query(where("_id").is(id)), new Update().inc("revision", 1L), "trading_guards");
    }

    public static boolean suspended(MongoTemplate db, long id) {
        return db.exists(query(where("_id").is(id).and("status").is("SUSPENDED")), TradingStatus.class);
    }

    public static void requireActive(MongoTemplate db, Long... ids) {
        if (Arrays.stream(ids).anyMatch(id -> id == null || id <= 0))
            throw new ResponseStatusException(CONFLICT, "交易會員資料不完整");
        Arrays.stream(ids).distinct().sorted().forEach(id -> {
            touch(db, id);
            if (suspended(db, id)) throw new ResponseStatusException(FORBIDDEN, "交易權限暫停，無法建立新交易");
        });
    }

    /**
     * 僅供同一交易內必定條件更新競標商品的出價流程使用。
     * ListingSuspension.freeze 會寫入賣家的每件開放競標，與出價在商品上互斥。
     * 新買家尚未成為最高出價者，freeze 可能找不到商品，故仍需寫入買家保護紀錄。
     */
    public static void requireBidAllowed(MongoTemplate db, Long bidder, Long seller) {
        if (seller == null || seller <= 0)
            throw new ResponseStatusException(CONFLICT, "交易會員資料不完整");
        requireActive(db, bidder);
        if (suspended(db, seller))
            throw new ResponseStatusException(FORBIDDEN, "交易權限暫停，無法建立新交易");
    }

    public static void afterCommit(Runnable event) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            event.run();
            return;
        }
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override public void afterCommit() { event.run(); }
                });
    }
}
