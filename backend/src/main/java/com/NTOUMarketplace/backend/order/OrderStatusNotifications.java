package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.notification.NotificationService;
import com.NTOUMarketplace.backend.notification.OrderNotificationStream;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class OrderStatusNotifications {
    private final NotificationService notifications;
    private final OrderNotificationStream stream;

    public OrderStatusNotifications(NotificationService notifications, OrderNotificationStream stream) {
        this.notifications = notifications;
        this.stream = stream;
    }

    void changed(Order order, Long actor, String title) {
        boolean notifyBuyer = actor.equals(order.getSellerId());
        Long recipient = notifyBuyer ? order.getBuyerId() : order.getSellerId();
        String actorName = notifyBuyer ? "賣家" : "買家";
        String heading = title.replaceFirst("^對方", actorName);
        String content = order.getItems() == null || order.getItems().isEmpty()
                ? "請查看訂單詳情。"
                : "商品：" + OrderNotificationOutbox.summarize(order.getItems());
        notifications.createNotification(recipient, notifyBuyer ? "PURCHASE_UPDATED" : "SALE_UPDATED",
                heading, content, "ORDER", order.getId());
        refresh(order);
    }

    void refresh(Order order) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    broadcast(order);
                }
            });
        } else {
            broadcast(order);
        }
    }

    private void broadcast(Order order) {
        for (Long member : new Long[]{order.getBuyerId(), order.getSellerId()}) {
            try {
                stream.orderChanged(member);
            } catch (RuntimeException ex) {
                LoggerFactory.getLogger(OrderStatusNotifications.class)
                        .warn("訂單已更新，推播失敗 orderId={}", order.getId(), ex);
            }
        }
    }
}
