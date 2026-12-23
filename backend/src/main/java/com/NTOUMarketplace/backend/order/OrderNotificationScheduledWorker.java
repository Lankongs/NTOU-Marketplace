
package com.NTOUMarketplace.backend.order;

import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import org.springframework.scheduling.annotation.Scheduled;

// 不加 @Component。
// 只有啟用 SchedulingConfig 時，才會建立這個 Worker。
public class OrderNotificationScheduledWorker {

    private static final Logger log =
            LoggerFactory.getLogger(
                    OrderNotificationScheduledWorker.class
            );

    // 每次最多檢查 20 筆
    private static final int BATCH_SIZE = 20;

    // 首次派送 1 次 + 重試最多 3 次
    private static final int MAX_ATTEMPTS =
            OrderNotificationRetryPolicy.MAX_RETRIES + 1;

    private final MongoTemplate mongoTemplate;
    private final OrderNotificationDispatcher dispatcher;

    public OrderNotificationScheduledWorker(
            MongoTemplate mongoTemplate,
            OrderNotificationDispatcher dispatcher) {

        this.mongoTemplate = mongoTemplate;
        this.dispatcher = dispatcher;
    }

    // 預設每 10 秒執行一次。
    // fixedDelay 表示前一次執行結束後，再等待指定時間。
    @Scheduled(
            fixedDelayString =
                    "${order.notifications.poll-delay-ms:10000}",
            initialDelayString =
                    "${order.notifications.initial-delay-ms:10000}"
    )
    public void dispatchPendingNotifications() {

        Instant now = Instant.now();

        // ==========================================
        // 條件一：尚未派送、且已達可重試時間
        // ==========================================

        Criteria pendingCriteria = new Criteria()
                .andOperator(
                        Criteria.where("status")
                                .is("pending"),

                        Criteria.where("attempts")
                                .lt(MAX_ATTEMPTS),

                        new Criteria().orOperator(
                                Criteria.where("nextRetryAt")
                                        .is(null),

                                Criteria.where("nextRetryAt")
                                        .lte(now)
                        )
                );

        // ==========================================
        // 條件二：處理中但租約已逾期
        // ==========================================

        Criteria expiredCriteria = new Criteria()
                .andOperator(
                        Criteria.where("status")
                                .is("processing"),

                        Criteria.where("leaseUntil")
                                .lte(now)
                );

        // ==========================================
        // 找出符合其中一種條件的事件
        // ==========================================

        Query query = new Query(
                new Criteria().orOperator(
                        pendingCriteria,
                        expiredCriteria
                )
        );

        // 優先處理較早建立的事件
        query.with(
                Sort.by(
                        Sort.Direction.ASC,
                        "createdAt"
                )
        );

        // 限制單次讀取的事件數量
        query.limit(BATCH_SIZE);

        List<OrderNotificationOutbox> events;

        try {
            events = mongoTemplate.find(
                    query,
                    OrderNotificationOutbox.class
            );

        } catch (RuntimeException ex) {

            log.error(
                    "查詢待派送訂單通知失敗",
                    ex
            );

            return;
        }

        // ==========================================
        // 逐筆交給既有 Dispatcher
        // ==========================================

        for (OrderNotificationOutbox event : events) {

            if (event == null
                    || event.getOrderId() == null
                    || event.getOrderId().isBlank()) {

                log.warn(
                        "略過缺少訂單 ID 的通知事件"
                );

                continue;
            }

            try {
                boolean dispatched =
                        dispatcher.dispatchOne(
                                event.getOrderId()
                        );

                if (dispatched) {
                    log.info(
                            "訂單通知派送成功，orderId={}",
                            event.getOrderId()
                    );
                }

            } catch (RuntimeException ex) {

                // 單筆失敗不影響其他通知
                // 重試狀態由 Dispatcher 和 CompletionService 管理
                log.error(
                        "訂單通知派送失敗，orderId={}",
                        event.getOrderId(),
                        ex
                );
            }
        }
    }
}
