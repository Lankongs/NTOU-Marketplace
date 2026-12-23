
package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.notification.NotificationService;
import com.NTOUMarketplace.backend.notification.OrderNotificationStream;
import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.stereotype.Component;

// 將已領取的訂單通知事件交給現有 NotificationService
@Component
public class OrderNotificationSenderImpl
        implements OrderNotificationSender {

    private final NotificationService notificationService;

    private final OrderNotificationStream stream;

    // 由 Spring Boot 自動提供通知服務
    public OrderNotificationSenderImpl(
            NotificationService notificationService) {

        this(notificationService, null);
    }

    @Autowired
    public OrderNotificationSenderImpl(
            NotificationService notificationService, OrderNotificationStream stream) {
        this.notificationService = notificationService;
        this.stream = stream;
    }

    // 將通知事件送交團隊原本的通知系統
    @Override
    public void send(OrderNotificationOutbox event) {

        // 通知事件不可為空
        if (event == null) {
            throw new IllegalArgumentException(
                    "通知事件不可為空");
        }

        // 必須已由 ClaimService 領取，才能執行派送
        if (!"processing".equals(event.getStatus())) {
            throw new IllegalStateException(
                    "只有 processing 狀態的通知可以派送");
        }

        // 確認有有效的領取識別碼
        if (event.getClaimToken() == null
                || event.getClaimToken().isBlank()) {

            throw new IllegalStateException(
                    "通知缺少領取識別碼");
        }

        // 呼叫原本的 NotificationService
        // 依據訂單 ID 防止重複建立通知
        String summary = event.getOrderSummary();
        notificationService.notifyOrderPlacedOnce(
                event.getSellerId(),
                event.getOrderId(),
                event.getProductId(),
                summary == null ? event.getProductName() : summary
        );
        if (stream != null) {
            stream.notifySeller(event.getSellerId());
        }
    }
}
