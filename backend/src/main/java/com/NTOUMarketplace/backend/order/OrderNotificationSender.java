
package com.NTOUMarketplace.backend.order;

// 訂單通知的發送介面
// 後續會由現有 NotificationService 的整合類別實作
public interface OrderNotificationSender {

    // 將一筆訂單通知事件送交通知系統
    void send(OrderNotificationOutbox event);
}
