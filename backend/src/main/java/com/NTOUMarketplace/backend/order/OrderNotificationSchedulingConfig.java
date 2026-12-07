
package com.NTOUMarketplace.backend.order;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import org.springframework.data.mongodb.core.MongoTemplate;

// 預設不啟用通知排程。
// 必須明確設定 order.notifications.scheduler-enabled=true
// 才會建立 Dispatcher、Worker，並啟用排程。
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        prefix = "order.notifications",
        name = "scheduler-enabled",
        havingValue = "true",
        matchIfMissing = false
)
@EnableScheduling
public class OrderNotificationSchedulingConfig {

    // 建立既有的 Dispatcher
    @Bean
    public OrderNotificationDispatcher orderNotificationDispatcher(
            OrderNotificationClaimService claimService,
            OrderNotificationRecoveryService recoveryService,
            OrderNotificationSender sender,
            OrderNotificationClaimCompletionService completionService) {

        return new OrderNotificationDispatcher(
                claimService,
                recoveryService,
                sender,
                completionService
        );
    }

    // 建立負責定期搜尋通知的 Worker
    @Bean
    public OrderNotificationScheduledWorker
            orderNotificationScheduledWorker(
                    MongoTemplate mongoTemplate,
                    OrderNotificationDispatcher dispatcher) {

        return new OrderNotificationScheduledWorker(
                mongoTemplate,
                dispatcher
        );
    }
}
