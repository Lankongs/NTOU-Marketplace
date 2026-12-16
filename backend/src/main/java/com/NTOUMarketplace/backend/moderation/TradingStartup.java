package com.NTOUMarketplace.backend.moderation;

import com.NTOUMarketplace.backend.product.AuctionAward;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ApplicationArguments;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import static org.springframework.data.domain.Sort.Direction.ASC;
import static org.springframework.data.mongodb.core.query.Query.query;
import static org.springframework.data.mongodb.core.query.Criteria.where;

@Component
public class TradingStartup implements ApplicationRunner {
    private final MongoTemplate db;
    private final TransactionTemplate tx;

    public TradingStartup(MongoTemplate db, MongoTransactionManager manager) {
        this.db = db;
        this.tx = new TransactionTemplate(manager);
    }

    @Override public void run(ApplicationArguments args) {
        db.indexOps(AuctionAward.class).createIndex(new Index().on("reported", ASC).on("orderId", ASC).on("awardedAt", ASC));
        if (!db.collectionExists("trading_guards")) db.createCollection("trading_guards");
        // PR 1 期間已停權的會員也必須下架既有商品。
        for (var s : db.find(query(where("status").is("SUSPENDED")), TradingStatus.class)) {
            tx.executeWithoutResult(status -> {
                if (TradingGuard.suspended(db, s.id())) ListingSuspension.freeze(db, s.id());
            });
        }
    }
}
