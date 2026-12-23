package com.NTOUMarketplace.backend.order;

import java.time.Instant;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class ReceiptWorker {
    private final MongoTemplate db;
    private final OrderStatusService service;

    public ReceiptWorker(MongoTemplate db, OrderStatusService service) {
        this.db = db;
        this.service = service;
    }

    @jakarta.annotation.PostConstruct
    void ensureIndex() {
        db.indexOps(Order.class).createIndex(new org.springframework.data.mongodb.core.index.Index()
                .on("status", Sort.Direction.ASC).on("autoCompleteAt", Sort.Direction.ASC)
                .named("order_receipt_due"));
    }

    @Scheduled(fixedDelayString = "${order.receipt.scan-ms:60000}", initialDelay = 10000)
    public void scan() {
        Query query = Query.query(OrderStatusService.due(Instant.now()))
                .with(Sort.by("autoCompleteAt")).limit(100);
        query.fields().include("_id");
        for (Order order : db.find(query, Order.class)) {
            try {
                service.completeIfDue(order.getId());
            } catch (RuntimeException ex) {
                org.slf4j.LoggerFactory.getLogger(ReceiptWorker.class)
                        .warn("訂單自動完成失敗，請檢查訂單 {}", order.getId(), ex);
            }
        }
    }
}
